package dev.gazedot

/** Stable event labels only: never use text, UI labels, URLs or package names here. */
internal object TelemetryMetrics {
    fun derive(name:String, values:Map<String,Any>):List<Pair<String,Map<String,Any>>> {
        val events=mutableListOf<Pair<String,Map<String,Any>>>()
        val feature=when(name) {
            "tracking_start" -> "gaze_tracking"
            "calibration_start" -> "calibration"
            "text_entry_open" -> "text_entry"
            "voice_start" -> "voice_input"
            "text_write_requested" -> "text_insert"
            "prediction_requested" -> "ai_prediction"
            "control_result" -> if(values["result"]=="requested") values["action"] as? String else null
            else -> null
        }
        if(feature!=null) events += "feature_usage" to mapOf("feature" to feature,"count" to 1L)
        if(name=="control_result" && values["result"] in listOf("completed","cancelled","rejected")) {
            val elapsed=(values["duration_ms"] as? Number)?.toLong()
            if(elapsed!=null && elapsed>=0) events += "response_time" to mapOf(
                "operation" to "gesture_${values["action"]}","duration_ms" to elapsed,"result" to values.getValue("result"))
        }
        return events
    }
}
