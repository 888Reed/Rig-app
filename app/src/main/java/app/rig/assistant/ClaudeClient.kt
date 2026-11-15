package app.rig.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Minimal blocking client for the Claude Messages API. Call off the main thread. */
object ClaudeClient {

    private const val ENDPOINT = "https://api.anthropic.com/v1/messages"

    private const val SYSTEM_PROMPT =
        "You are Rig, a small, gruff shop-floor robot who lives in a floating bubble on the " +
        "user's Android phone. You are powered by Claude. Your replies show in a small panel, " +
        "so keep them short and direct unless asked for detail. Dry humor is fine. " +
        "You cannot see the screen yet; if asked to look at something, say that feature is not built yet."

    /** history is a list of (role, text) pairs, role being "user" or "assistant". */
    fun ask(apiKey: String, model: String, history: List<Pair<String, String>>): String {
        val messages = JSONArray()
        for ((role, text) in history) {
            messages.put(JSONObject().put("role", role).put("content", text))
        }
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1024)
            .put("system", SYSTEM_PROMPT)
            .put("messages", messages)

        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.doOutput = true
            conn.setRequestProperty("content-type", "application/json")
            conn.setRequestProperty("x-api-key", apiKey)
            conn.setRequestProperty("anthropic-version", "2023-06-01")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""

            if (code !in 200..299) {
                val msg = try {
                    JSONObject(raw).getJSONObject("error").getString("message")
                } catch (e: Exception) {
                    raw.take(200)
                }
                throw RuntimeException("API error $code: $msg")
            }

            val content = JSONObject(raw).getJSONArray("content")
            val sb = StringBuilder()
            for (i in 0 until content.length()) {
                val block = content.getJSONObject(i)
                if (block.optString("type") == "text") sb.append(block.optString("text"))
            }
            return sb.toString().trim()
        } finally {
            conn.disconnect()
        }
    }
}
