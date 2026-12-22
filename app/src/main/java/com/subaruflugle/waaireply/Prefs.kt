package com.subaruflugle.waaireply

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.util.UUID

object Prefs {

    const val DEFAULT_ENDPOINT = "https://mo-ai-api.adhm60160.workers.dev"
    const val DEFAULT_MODEL = "@cf/meta/llama-3.3-70b-instruct-fp8-fast"

    val MODELS = listOf(
        "@cf/meta/llama-3.3-70b-instruct-fp8-fast" to "Llama 3.3 70B",
        "@cf/google/gemma-4-26b-a4b-it" to "Gemma 4",
        "@cf/qwen/qwen3.8-27b" to "Qwen 3.8",
        "@cf/mistralai/mistral-small-3.1-24b-instruct" to "Mistral Small 3.1",
        "@cf/zai-org/glm-4.7-flash" to "GLM 4.7 Flash"
    )

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("wa_ai_reply", Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = sp(c).getBoolean("enabled", false)
    fun setEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("enabled", v).apply()

    fun groups(c: Context): Boolean = sp(c).getBoolean("groups", false)
    fun setGroups(c: Context, v: Boolean) = sp(c).edit().putBoolean("groups", v).apply()

    fun instructions(c: Context): String = sp(c).getString("instructions", "") ?: ""
    fun setInstructions(c: Context, v: String) = sp(c).edit().putString("instructions", v).apply()

    fun endpoint(c: Context): String {
        val v = sp(c).getString("endpoint", DEFAULT_ENDPOINT) ?: DEFAULT_ENDPOINT
        return if (v.isBlank()) DEFAULT_ENDPOINT else v
    }

    fun setEndpoint(c: Context, v: String) = sp(c).edit().putString("endpoint", v).apply()

    fun model(c: Context): String {
        val v = sp(c).getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        return if (v.isBlank()) DEFAULT_MODEL else v
    }

    fun setModel(c: Context, v: String) = sp(c).edit().putString("model", v).apply()

    fun maxPerHour(c: Context): Int = sp(c).getInt("maxPerHour", 30)
    fun setMaxPerHour(c: Context, v: Int) = sp(c).edit().putInt("maxPerHour", v).apply()

    fun cooldownMinutes(c: Context): Int = sp(c).getInt("cooldown", 1)
    fun setCooldownMinutes(c: Context, v: Int) = sp(c).edit().putInt("cooldown", v).apply()

    fun uid(c: Context): String {
        val existing = sp(c).getString("uid", null)
        if (existing != null && existing.isNotBlank()) return existing
        val fresh = UUID.randomUUID().toString().replace("-", "")
        sp(c).edit().putString("uid", fresh).apply()
        return fresh
    }

    private fun stamps(c: Context): JSONObject = try {
        JSONObject(sp(c).getString("stamps", "{}") ?: "{}")
    } catch (t: Throwable) {
        JSONObject()
    }

    private fun save(c: Context, o: JSONObject) {
        val cut = System.currentTimeMillis() - 24L * 3600_000L
        val out = JSONObject()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val at = o.optLong(k, 0)
            if (at >= cut) out.put(k, at)
        }
        sp(c).edit().putString("stamps", out.toString()).apply()
    }

    fun seen(c: Context, key: String): Boolean {
        val at = stamps(c).optLong(key, 0)
        return at > 0 && System.currentTimeMillis() - at < 24L * 3600_000L
    }

    fun markSeen(c: Context, key: String) {
        val o = stamps(c)
        o.put(key, System.currentTimeMillis())
        save(c, o)
    }

    fun chatCoolingDown(c: Context, chatKey: String): Boolean {
        val at = stamps(c).optLong("chat:" + chatKey, 0)
        return at > 0 && System.currentTimeMillis() - at < cooldownMinutes(c) * 60_000L
    }

    fun markChat(c: Context, chatKey: String) {
        val o = stamps(c)
        o.put("chat:" + chatKey, System.currentTimeMillis())
        save(c, o)
    }

    fun repliesLastHour(c: Context): Int {
        val o = stamps(c)
        val cut = System.currentTimeMillis() - 3600_000L
        var n = 0
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.startsWith("reply:") && o.optLong(k, 0) >= cut) n++
        }
        return n
    }

    fun markReply(c: Context) {
        val o = stamps(c)
        val now = System.currentTimeMillis()
        o.put("reply:" + now, now)
        save(c, o)
    }
}
