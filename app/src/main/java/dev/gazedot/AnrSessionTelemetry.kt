package dev.gazedot

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Independent of gaze/UI. OS ANR terminations only, not a main-thread watchdog. */
internal object AnrSessionTelemetry {
    private val worker = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var allowed = false
    @Volatile private var connection: HttpURLConnection? = null
    private var scheduled = false
    private var activeId: String? = null
    private const val RETENTION = 30L * 86400000

    fun setEnabled(context: Context, enabled: Boolean) {
        if (Build.VERSION.SDK_INT < 30) return
        allowed = enabled
        if (!enabled) connection?.disconnect()
        val app = context.applicationContext
        worker.execute {
            val prefs = app.getSharedPreferences("anr_sessions_v1", Context.MODE_PRIVATE)
            if (!enabled || !allowed) {
                prefs.edit().clear().commit(); activeId = null
                return@execute
            }
            runCatching {
                val now = System.currentTimeMillis()
                val records = load(app)
                val manager = app.getSystemService(ActivityManager::class.java)
                // Do not replace processStateSummary: Crashlytics may use it.
                manager.getHistoricalProcessExitReasons(null, 0, 64)
                    .filter { it.processName == Application.getProcessName() && it.reason == ApplicationExitInfo.REASON_ANR }
                    .forEach { exit ->
                        val matched = AnrSessionMatch.find(records.map {
                            ProcessSession(it.getString("id"), it.getInt("pid"), it.getLong("started"))
                        }, exit.pid, exit.timestamp)
                        records.firstOrNull { it.getString("id") == matched }?.put("anr", true)
                    }
                if (activeId == null) {
                    activeId = UUID.randomUUID().toString()
                    records.add(JSONObject().put("id", activeId).put("started", now)
                        .put("build", BuildConfig.VERSION_CODE).put("pid", Process.myPid()).put("anr", false))
                }
                save(app, records)
                upload(app)
            }
            if (!scheduled) {
                scheduled = true
                worker.scheduleWithFixedDelay({ runCatching { if (allowed) upload(app) } }, 15, 15, TimeUnit.MINUTES)
            }
        }
    }

    private fun load(context: Context): MutableList<JSONObject> {
        val text = context.getSharedPreferences("anr_sessions_v1", Context.MODE_PRIVATE).getString("records", "[]")
        val array = runCatching { JSONArray(text) }.getOrDefault(JSONArray())
        val now = System.currentTimeMillis()
        return (0 until array.length()).map { array.getJSONObject(it) }
            .filter { it.getLong("started") in (now - RETENTION + 60000)..now }.takeLast(128).toMutableList()
    }
    private fun save(context: Context, records: List<JSONObject>) {
        context.getSharedPreferences("anr_sessions_v1", Context.MODE_PRIVATE).edit()
            .putString("records", JSONArray(records.takeLast(128)).toString()).commit()
    }
    private fun upload(context: Context) {
        if (!allowed) return
        val records = load(context)
        if (records.isEmpty()) return
        val sessions = JSONArray(records.map { r -> JSONObject().put("id", r.getString("id"))
            .put("started", r.getLong("started")).put("build", r.getInt("build")).put("anr", r.getBoolean("anr")) })
        val body = JSONObject().put("sessions", sessions).toString().toByteArray(Charsets.UTF_8)
        val base = BuildConfig.PREDICTION_SERVER_URL.trimEnd('/')
        val uri = URI(base)
        if (uri.scheme != "https" || uri.host == null || uri.userInfo != null || uri.query != null) return
        val path = "/v1/telemetry/sessions"
        val conn = URI(base + path).toURL().openConnection() as HttpURLConnection
        connection = conn
        try {
            conn.requestMethod = "POST"; conn.instanceFollowRedirects = false
            conn.connectTimeout = 5000; conn.readTimeout = 5000; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            InstallationProof.headers(path, body).forEach { (k,v) -> conn.setRequestProperty(k,v) }
            if (!allowed) return
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            context.getSharedPreferences("anr_sessions_v1", Context.MODE_PRIVATE).edit()
                .putInt("last_http", code).putLong("last_attempt", System.currentTimeMillis()).apply()
            // Keep the bounded ledger after acknowledgement: a later launch can add an ANR.
            // Server-side idempotency makes network retries and replays safe for counters.
        } finally { conn.disconnect(); connection = null }
    }
}
