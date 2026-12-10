package com.parctube.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** "Play next" queue that survives restarts. Videos play in order before autoplay suggestions. */
object PlaybackQueue {
    private lateinit var prefs: SharedPreferences
    private val _items = MutableStateFlow<List<Video>>(emptyList())
    val items: StateFlow<List<Video>> = _items.asStateFlow()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("parctube_queue", Context.MODE_PRIVATE)
        _items.value = runCatching { decode(prefs.getString("queue", "[]")!!) }.getOrDefault(emptyList())
    }

    fun add(video: Video) = set(_items.value.filterNot { it.id == video.id } + video)
    fun remove(video: Video) = set(_items.value.filterNot { it.id == video.id })
    fun clear() = set(emptyList())
    fun contains(id: String) = _items.value.any { it.id == id }

    /** Removes and returns the next queued video. */
    fun pop(): Video? = _items.value.firstOrNull()?.also { set(_items.value.drop(1)) }

    private fun set(list: List<Video>) {
        _items.value = list
        prefs.edit().putString("queue", encode(list)).apply()
    }

    private fun encode(list: List<Video>) = JSONArray(list.map { v ->
        JSONObject()
            .put("id", v.id).put("title", v.title).put("channel", v.channel)
            .put("channelId", v.channelId ?: "").put("thumb", v.thumbnailUrl ?: "")
            .put("duration", v.durationMs)
    }).toString()

    private fun decode(json: String): List<Video> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Video(
                id = o.getString("id"),
                title = o.optString("title"),
                channel = o.optString("channel"),
                channelId = o.optString("channelId").ifBlank { null },
                thumbnailUrl = o.optString("thumb").ifBlank { null },
                durationMs = o.optLong("duration"),
            )
        }
    }
}
