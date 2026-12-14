package com.axonai.blade

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

const val MODEL = "gemini-2.5-flash"

const val SYSTEM = "You are Axon Ai, a warm, thoughtful and direct AI assistant. " +
    "Always reply in the same language the user writes in. Be clear and concise, avoid filler. " +
    "Use Markdown (short lists, **bold**, code blocks, tables) only when it really helps."

object Cfg {
    const val API_KEY = "AIzaSyDzwcsJhDaRXrAJuh3BHHc69h-EgiUzWKY"
    const val AUTH_DOMAIN = "test-323ad.firebaseapp.com"
    const val PROJECT_ID = "test-323ad"
    const val APP_ID = "1:375158877053:web:72f6709c43bcea66a47a14"
}

@Volatile
private var live: HttpURLConnection? = null

fun abort() {
    val c = live ?: return
    Thread { runCatching { c.disconnect() } }.start()
}

suspend fun stream(key: String, hist: List<Pair<String, String>>, onText: (String) -> Unit) {
    val contents = JSONArray()
    hist.forEach { (role, text) ->
        contents.put(
            JSONObject().put("role", role)
                .put("parts", JSONArray().put(JSONObject().put("text", text)))
        )
    }
    val body = JSONObject()
        .put("contents", contents)
        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
        .toString()

    val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:streamGenerateContent?alt=sse")
        .openConnection() as HttpURLConnection
    live = c
    try {
        c.requestMethod = "POST"
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("x-goog-api-key", key)
        c.doOutput = true
        c.connectTimeout = 20000
        c.readTimeout = 60000
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        if (code !in 200..299) {
            val err = c.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            val msg = runCatching { JSONObject(err).getJSONObject("error").getString("message") }.getOrDefault(err)
            throw RuntimeException("Error $code: $msg")
        }
        c.inputStream.bufferedReader().use { r ->
            while (true) {
                val line = r.readLine() ?: break
                currentCoroutineContext().ensureActive()
                if (!line.startsWith("data:")) continue
                val j = JSONObject(line.substring(5).trim())
                val parts = j.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                for (i in 0 until parts.length()) {
                    val t = parts.getJSONObject(i).optString("text")
                    if (t.isNotEmpty()) onText(t)
                }
            }
        }
    } finally {
        if (live === c) live = null
        c.disconnect()
    }
}
