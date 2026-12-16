package de.bennyborn.vlcremote

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class PlayState { PLAYING, PAUSED, STOPPED }

data class VlcStatus(
    val state: PlayState,
    val timeSec: Int,
    val lengthSec: Int,
    /** Raw value 0..512, 256 = 100 %. */
    val volume: Int,
    /** File name of the current file, null if nothing is playing. */
    val fileName: String?,
)

data class PlaylistItem(val id: String, val name: String, val uri: String, val isCurrent: Boolean)

data class BrowseEntry(val name: String, val uri: String, val isFile: Boolean)

class WrongPasswordException : IOException("Wrong password")

/**
 * Talks to the Lua HTTP interface of VLC 3 (`/requests/status.json`, `playlist.json`, `browse.json`).
 * All errors surface as [IOException] ([WrongPasswordException] on 401).
 */
class VlcClient(settings: ConnectionSettings) {

    private val baseUrl: String
    private val authHeader: String

    init {
        val host = settings.host.trim().let { if (':' in it && !it.startsWith("[")) "[$it]" else it }
        baseUrl = "http://$host:${settings.port}/requests"
        // VLC uses basic auth with an empty user name.
        val credentials = ":${settings.password}".toByteArray(Charsets.UTF_8)
        authHeader = "Basic " + Base64.encodeToString(credentials, Base64.NO_WRAP)
    }

    suspend fun status(): VlcStatus = parseStatus(request("status.json"))

    /** E.g. command("seek", "val" to "+10s"). VLC's response is sometimes stale and is ignored. */
    suspend fun command(name: String, vararg params: Pair<String, String>) {
        request("status.json", listOf("command" to name) + params)
    }

    suspend fun playlist(): List<PlaylistItem> {
        val nodes = request("playlist.json").optJSONArray("children") ?: return emptyList()
        // Children of the root: playlist (id 1) and media library (id 2).
        // The name is translated depending on VLC's language, so look it up by id.
        var playlistNode: JSONObject? = null
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            if (node.optString("id") == "1") playlistNode = node
        }
        val node = playlistNode ?: nodes.optJSONObject(0) ?: return emptyList()
        val items = mutableListOf<PlaylistItem>()
        collectLeaves(node, items)
        return items
    }

    suspend fun browse(dirUri: String): List<BrowseEntry> {
        val elements = request("browse.json", listOf("uri" to dirUri)).optJSONArray("element")
            ?: return emptyList()
        val entries = mutableListOf<BrowseEntry>()
        for (i in 0 until elements.length()) {
            val e = elements.optJSONObject(i) ?: continue
            entries += BrowseEntry(
                name = e.optString("name"),
                uri = e.optString("uri"),
                isFile = e.optString("type") == "file",
            )
        }
        return entries
    }

    private fun collectLeaves(node: JSONObject, out: MutableList<PlaylistItem>) {
        if (node.optString("type") == "leaf") {
            out += PlaylistItem(
                id = node.optString("id"),
                name = node.optString("name"),
                uri = node.optString("uri"),
                isCurrent = node.optString("current") == "current",
            )
        }
        val children = node.optJSONArray("children") ?: return
        for (i in 0 until children.length()) {
            children.optJSONObject(i)?.let { collectLeaves(it, out) }
        }
    }

    private suspend fun request(path: String, params: List<Pair<String, String>> = emptyList()): JSONObject =
        withContext(Dispatchers.IO) {
            val query = params.joinToString("&") { (key, value) -> "$key=${encode(value)}" }
            val url = URL(if (query.isEmpty()) "$baseUrl/$path" else "$baseUrl/$path?$query")
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 2000
            conn.readTimeout = 3000
            conn.useCaches = false
            conn.setRequestProperty("Authorization", authHeader)
            try {
                when (val code = conn.responseCode) {
                    HttpURLConnection.HTTP_OK -> {
                        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        try {
                            JSONObject(body)
                        } catch (e: JSONException) {
                            throw IOException("No valid response from VLC", e)
                        }
                    }
                    HttpURLConnection.HTTP_UNAUTHORIZED -> throw WrongPasswordException()
                    else -> throw IOException("HTTP $code")
                }
            } finally {
                conn.disconnect()
            }
        }

    /** "+" must arrive as %2B (otherwise "+10s" turns into " 10s"), spaces as %20. */
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun parseStatus(json: JSONObject): VlcStatus {
        val state = when (json.optString("state")) {
            "playing" -> PlayState.PLAYING
            "paused" -> PlayState.PAUSED
            else -> PlayState.STOPPED
        }
        val meta = json.optJSONObject("information")
            ?.optJSONObject("category")
            ?.optJSONObject("meta")
        val fileName = if (state == PlayState.STOPPED || meta == null) {
            null
        } else {
            meta.optString("filename").ifBlank { meta.optString("title") }.ifBlank { null }
        }
        return VlcStatus(
            state = state,
            timeSec = json.optInt("time").coerceAtLeast(0),
            lengthSec = json.optInt("length").coerceAtLeast(0),
            volume = json.optInt("volume").coerceAtLeast(0),
            fileName = fileName,
        )
    }
}
