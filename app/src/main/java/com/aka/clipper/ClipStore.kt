package com.aka.clipper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ClipRecord(
    val id: Long,
    val runId: Long,
    val start: Int,
    val end: Int,
    val score: Float,
    val hook: String,
    val plain: String,
    val current: String,
    val style: Int,
    val hookOn: Boolean,
    val src: String,
    val srcW: Int,
    val srcH: Int
)

/** Remembers the finished clips, so they are still there when the app is opened again. */
object ClipStore {

    private fun file(ctx: Context) = File(ctx.filesDir, "clips.json")

    fun load(ctx: Context): List<ClipRecord> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            val out = ArrayList<ClipRecord>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    ClipRecord(
                        o.getLong("id"), o.getLong("runId"), o.getInt("start"), o.getInt("end"),
                        o.optDouble("score", 0.0).toFloat(), o.optString("hook", ""),
                        o.getString("plain"), o.getString("current"), o.optInt("style", -1),
                        o.optBoolean("hookOn", false), o.optString("src", ""),
                        o.optInt("srcW", 1920), o.optInt("srcH", 1080)
                    )
                )
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(ctx: Context, list: List<ClipRecord>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(
                JSONObject()
                    .put("id", r.id).put("runId", r.runId).put("start", r.start).put("end", r.end)
                    .put("score", r.score.toDouble()).put("hook", r.hook)
                    .put("plain", r.plain).put("current", r.current).put("style", r.style)
                    .put("hookOn", r.hookOn).put("src", r.src).put("srcW", r.srcW).put("srcH", r.srcH)
            )
        }
        try {
            file(ctx).writeText(arr.toString())
        } catch (e: Exception) {
            // not fatal
        }
    }
}
