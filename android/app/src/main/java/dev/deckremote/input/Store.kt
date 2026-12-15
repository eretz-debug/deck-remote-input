package dev.deckremote.input

import android.content.Context
import android.net.Uri
import org.json.JSONArray

data class Connection(val host: String, val port: Int, val token: String) {
    val isComplete get() = host.isNotBlank() && port in 1..65535 && token.isNotBlank()

    companion object {
        const val DEFAULT_PORT = 8765

        /** Parses the plugin's QR code: dri://<host>:<port>?token=<token> */
        fun fromQr(text: String): Connection? {
            val uri = runCatching { Uri.parse(text.trim()) }.getOrNull() ?: return null
            if (uri.scheme != "dri") return null
            val host = uri.host ?: return null
            val token = uri.getQueryParameter("token") ?: return null
            val port = if (uri.port > 0) uri.port else DEFAULT_PORT
            return Connection(host, port, token.uppercase())
        }
    }
}

/** WoW chat channels. A message that already starts with "/" is sent as-is. */
enum class Channel(val label: String, val prefix: String) {
    NONE("기본", ""),
    SAY("일반", "/s "),
    PARTY("파티", "/p "),
    GUILD("길드", "/g "),
    RAID("공격대", "/ra "),
    INSTANCE("인스턴스", "/i "),
    YELL("외치기", "/y "),
    WHISPER("귓속말", "/w "),
}

fun composeMessage(text: String, channel: Channel, whisperTarget: String): String {
    val body = text.trim()
    if (body.startsWith("/")) return body
    return when (channel) {
        Channel.NONE -> body
        Channel.WHISPER -> if (whisperTarget.isBlank()) body else "/w ${whisperTarget.trim()} $body"
        else -> channel.prefix + body
    }
}

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("deck_remote_input", Context.MODE_PRIVATE)

    var connection: Connection
        get() = Connection(
            prefs.getString("host", "") ?: "",
            prefs.getInt("port", Connection.DEFAULT_PORT),
            prefs.getString("token", "") ?: "",
        )
        set(value) = prefs.edit()
            .putString("host", value.host.trim())
            .putInt("port", value.port)
            .putString("token", value.token.trim().uppercase())
            .apply()

    /** true: open chat with Enter and add channel prefixes. false: paste into whatever field is focused. */
    var chatMode: Boolean
        get() = prefs.getBoolean("chat_mode", true)
        set(value) = prefs.edit().putBoolean("chat_mode", value).apply()

    var sendNow: Boolean
        get() = prefs.getBoolean("send_now", true)
        set(value) = prefs.edit().putBoolean("send_now", value).apply()

    var channel: Channel
        get() = runCatching { Channel.valueOf(prefs.getString("channel", "NONE")!!) }.getOrDefault(Channel.NONE)
        set(value) = prefs.edit().putString("channel", value.name).apply()

    var whisperTarget: String
        get() = prefs.getString("whisper_target", "") ?: ""
        set(value) = prefs.edit().putString("whisper_target", value).apply()

    var presets: List<String>
        get() = prefs.getString("presets", null)?.let(::decodeList) ?: DEFAULT_PRESETS
        set(value) = prefs.edit().putString("presets", JSONArray(value).toString()).apply()

    var history: List<String>
        get() = prefs.getString("history", null)?.let(::decodeList) ?: emptyList()
        set(value) = prefs.edit().putString("history", JSONArray(value.take(MAX_HISTORY)).toString()).apply()

    private fun decodeList(json: String): List<String> = runCatching {
        val array = JSONArray(json)
        List(array.length()) { array.getString(it) }
    }.getOrDefault(emptyList())

    companion object {
        const val MAX_HISTORY = 15
        val DEFAULT_PRESETS = listOf(
            "안녕하세요",
            "반갑습니다",
            "감사합니다",
            "수고하셨습니다",
            "잠시만요",
            "죄송합니다",
            "ㄱㄱ",
            "/readycheck",
        )
    }
}
