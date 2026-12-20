package dev.deckremote.input

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/** Talks to the Deck Remote Input Decky plugin over the LAN. */
object DeckClient {
    const val MAX_CHARS = 255
    /** Limit when pasting into a focused field (macros, search); line breaks are kept there. */
    const val MAX_MULTILINE_CHARS = 1000

    fun maxChars(chatMode: Boolean) = if (chatMode) MAX_CHARS else MAX_MULTILINE_CHARS

    sealed interface Result {
        data class Ok(val chars: Int) : Result
        data class Fail(val message: String) : Result
    }

    data class Ping(val reachable: Boolean, val authorized: Boolean, val enabled: Boolean, val message: String)

    suspend fun ping(c: Connection): Ping = withContext(Dispatchers.IO) {
        if (!c.isComplete) return@withContext Ping(false, false, false, "연결 정보를 입력하세요")
        try {
            val (code, body) = request(c, "GET", "/api/ping", null, timeoutMs = 2500)
            if (code != 200 || body.optString("app") != "deck-remote-input") {
                Ping(false, false, false, "다른 기기가 응답했어요 ($code)")
            } else {
                val auth = body.optBoolean("auth")
                val enabled = body.optBoolean("enabled", true)
                val msg = when {
                    !auth -> "연결 코드가 맞지 않아요"
                    !enabled -> "스팀덱 플러그인이 꺼져 있어요"
                    else -> "연결됨 · v${body.optString("version")}"
                }
                Ping(true, auth, enabled, msg)
            }
        } catch (e: IOException) {
            Ping(false, false, false, networkMessage(e))
        }
    }

    /**
     * @param chatMode true: the plugin opens chat (Enter) first and may close it (Esc) after sending,
     *                 per its own settings. false: paste into the focused field only — no Enter before, no Esc after,
     *                 and line breaks are kept (multi-line macros).
     */
    suspend fun send(c: Connection, text: String, sendNow: Boolean, chatMode: Boolean = true): Result = withContext(Dispatchers.IO) {
        if (!c.isComplete) return@withContext Result.Fail("먼저 스팀덱과 연결하세요")
        val payload = JSONObject().put("text", text).put("send", sendNow)
        if (!chatMode) payload.put("open", false).put("close", false).put("multiline", true)
        try {
            val (code, body) = request(c, "POST", "/api/send", payload, timeoutMs = 8000)
            if (code == 200 && body.optBoolean("ok")) {
                Result.Ok(body.optInt("chars"))
            } else {
                Result.Fail(body.optString("message").ifBlank { "실패 (${body.optString("error", code.toString())})" })
            }
        } catch (e: IOException) {
            Result.Fail(networkMessage(e))
        }
    }

    private fun networkMessage(e: IOException): String {
        // Include the OS error (ECONNREFUSED, EHOSTUNREACH, EPERM...) so a failure can be diagnosed.
        val detail = Regex("E[A-Z]{3,}").find(e.message.orEmpty())?.value ?: e.javaClass.simpleName
        return when (e) {
            is SocketTimeoutException -> "응답이 없어요 ($detail). 같은 Wi-Fi인지 확인하세요"
            is ConnectException -> "스팀덱에 연결할 수 없어요 ($detail)"
            else -> "네트워크 오류 ($detail)"
        }
    }

    private fun request(c: Connection, method: String, path: String, body: JSONObject?, timeoutMs: Int): Pair<Int, JSONObject> {
        val conn = URL("http://${c.host}:${c.port}$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 2500
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Authorization", "Bearer ${c.token}")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
            return code to json
        } finally {
            conn.disconnect()
        }
    }
}
