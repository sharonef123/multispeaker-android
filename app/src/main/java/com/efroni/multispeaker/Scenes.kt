package com.efroni.multispeaker

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class SceneItem(
    val on: Boolean, val vol: Float, val delay: Int,
    val mode: Int, val muted: Boolean, val eq: FloatArray
)

class Scene(val name: String, val items: Map<String, SceneItem>)

/** תרחישים: תצורת רמקולים שמורה (למשל "סלון" או "גינה"). נשמרים מקומית בלבד. */
object SceneStore {
    private const val PREFS = "scenes"

    fun load(ctx: Context): List<Scene> = try {
        val arr = JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("list", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val its = o.getJSONObject("items")
            Scene(o.getString("name"), its.keys().asSequence().associateWith { k ->
                val j = its.getJSONObject(k)
                val e = j.getJSONArray("eq")
                SceneItem(
                    j.getBoolean("on"), j.getDouble("vol").toFloat(), j.getInt("delay"),
                    j.getInt("mode"), j.getBoolean("mute"),
                    FloatArray(EqSpec.FREQS.size) { n -> if (n < e.length()) e.getDouble(n).toFloat() else 0f }
                )
            })
        }
    } catch (_: Exception) { emptyList() }

    fun saveAll(ctx: Context, list: List<Scene>) {
        val arr = JSONArray()
        list.forEach { s ->
            val its = JSONObject()
            s.items.forEach { (k, v) ->
                its.put(k, JSONObject().put("on", v.on).put("vol", v.vol.toDouble()).put("delay", v.delay)
                    .put("mode", v.mode).put("mute", v.muted).put("eq", JSONArray(v.eq.map { it.toDouble() })))
            }
            arr.put(JSONObject().put("name", s.name).put("items", its))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("list", arr.toString()).apply()
    }

    fun capture(name: String, channels: List<Channel>) = Scene(
        name, channels.associate {
            it.key to SceneItem(it.enabled, it.volume, it.delayMs, it.mode, it.muted, it.eq.copyOf())
        }
    )

    /** רמקול שלא נמצא בתרחיש מכובה. */
    fun apply(scene: Scene, channels: List<Channel>) {
        channels.forEach { c ->
            val s = scene.items[c.key]
            if (s == null) { c.enabled = false; return@forEach }
            c.enabled = s.on; c.volume = s.vol; c.delayMs = s.delay
            c.mode = s.mode; c.muted = s.muted; c.setEqAll(s.eq)
        }
    }
}
