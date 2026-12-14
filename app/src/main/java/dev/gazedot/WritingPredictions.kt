package dev.gazedot

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

internal data class PredictionPolicy(val id: String)

/** Always-on online prediction. Only the NoTouch draft and opaque request metadata leave the device. */
internal class WritingPredictions(private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val session = UUID.randomUUID().toString()
    private val gate = PredictionGate()
    @Volatile private var generation = 0L
    @Volatile private var connection: HttpsURLConnection? = null
    private var ready: () -> Unit = {}
    var policy: PredictionPolicy? = null; private set
    @Volatile var active = false; private set
    var message = "온라인 예측을 준비하는 중…"; private set
    val candidates get() = gate.displayed
    private val endpoint = BuildConfig.PREDICTION_SERVER_URL.trim().trimEnd('/')
    val configured get() = endpoint.startsWith("https://") && runCatching { URL(endpoint).userInfo == null }.getOrDefault(false)

    private fun request(path: String, body: JSONObject? = null): JSONObject {
        check(configured)
        val c = URL(endpoint + path).openConnection() as HttpsURLConnection
        val began=SystemClock.elapsedRealtime()
        var outcome="error"
        val operation=if(path=="/v2/predictions") "ai_prediction" else "ai_config"
        if(operation=="ai_prediction") NoTouchTelemetry.event("prediction_requested")
        connection = c
        try {
            c.connectTimeout = 5_000; c.readTimeout = 25_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("X-NoTouch-Session", session)
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                InstallationProof.headers(path, bytes).forEach { (name, value) -> c.setRequestProperty(name, value) }
                c.outputStream.use { it.write(bytes) }
            }
            if (c.responseCode != 200) { outcome="http_${c.responseCode}";throw PredictionFailure(c.responseCode) }
            val bytes = c.inputStream.use { it.readBytesLimited(16_384) }
            return JSONObject(bytes.toString(Charsets.UTF_8)).also { outcome="success" }
        } finally {
            NoTouchTelemetry.response(operation,began,outcome)
            c.disconnect()
            if (connection === c) connection = null
        }
    }

    /** Loads the server policy and turns prediction on as soon as it is available. [onReady] runs on the main thread. */
    fun start(onReady: () -> Unit) {
        stop()
        ready = onReady
        if (!configured) { message = "AI 연결 주소가 아직 설정되지 않았어요. 직접 입력은 계속할 수 있어요."; changed(); onReady(); return }
        message = "온라인 예측을 준비하는 중…"; changed()
        val ticket = generation
        worker.execute {
            val policy = runCatching {
                val json = request("/v2/config")
                check(json.getBoolean("enabled"))
                PredictionPolicy(json.getString("policy_id")).also { check(it.id.isNotBlank()) }
            }.getOrNull()
            main.post {
                if (ticket != generation) return@post
                this.policy = policy
                active = policy != null
                message = if (policy == null) "AI 설정이 준비되지 않았거나 연결할 수 없어요. 직접 입력을 계속해 주세요." else "온라인 예측 사용 중"
                changed(); ready()
            }
        }
    }

    fun input(input: PredictionInput) {
        generation++; main.removeCallbacksAndMessages(null); connection?.disconnect()
        gate.input(input.version)
        changed()
        if (!active || input.text.isBlank()) return
        if (input.text.length > 2_000) { message = "긴 초안은 예측을 쉬어요. 직접 입력은 계속할 수 있어요."; changed(); return }
        val policy = policy ?: return
        val ticket = generation
        main.postDelayed({
            val timeout = Runnable {
                if (ticket == generation && active) {
                    generation++; connection?.disconnect()
                    message = "예측 시간이 초과됐어요. 직접 입력을 계속할 수 있어요."
                    changed()
                }
            }
            main.postDelayed(timeout, 30_000)
            worker.execute {
                if (ticket != generation || !active) return@execute
                val outcome = runCatching {
                    request("/v2/predictions", JSONObject().put("text", input.text)
                        .put("version", input.version).put("policy_id", policy.id))
                }
                val result = outcome.getOrNull()
                main.post {
                    main.removeCallbacks(timeout)
                    if (ticket != generation || !active) return@post
                    if ((outcome.exceptionOrNull() as? PredictionFailure)?.code == 412) {
                        // Server policy changed: fetch the new one and resume automatically.
                        start(ready); return@post
                    } else if ((outcome.exceptionOrNull() as? PredictionFailure)?.code == 429) {
                        message = "AI 사용량 한도에 도달했어요. 직접 입력을 계속할 수 있어요."
                    } else if ((outcome.exceptionOrNull() as? PredictionFailure)?.code == 401) {
                        message = "기기 인증에 실패했어요. 휴대폰의 날짜·시간 자동 설정을 확인해 주세요."
                    } else if (result == null || result.optLong("version", -1) != input.version) {
                        message = "예측을 가져오지 못했어요. 직접 입력을 계속할 수 있어요."
                    } else {
                        val words = result.optJSONArray("words") ?: JSONArray()
                        val replacements=result.optJSONArray("replacements") ?: JSONArray()
                        val suggestions=input.candidates((0 until words.length()).map { words.optString(it) }, result.optString("continuation"),
                            (0 until replacements.length()).map { replacements.optString(it) })
                        gate.offer(input.version, suggestions)
                        message = if(suggestions.isEmpty()) "추천이 없어요. 글자를 조금 더 입력해 주세요." else "후보를 선택하면 입력 내용을 교체해요"
                    }
                    changed()
                }
            }
        }, 350)
    }

    fun hold(held: Boolean) {
        if (gate.held == held) return
        gate.hold(held); changed()
    }
    fun stop() {
        generation++; active = false; main.removeCallbacksAndMessages(null)
        connection?.disconnect(); gate.clear()
        message = "온라인 예측을 사용하지 않고 있어요. 직접 입력은 계속할 수 있어요."
    }
    fun close() { stop(); worker.shutdownNow() }
}

private class PredictionFailure(val code: Int) : Exception()

private fun java.io.InputStream.readBytesLimited(limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(1_024)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        check(output.size() + count <= limit)
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}
