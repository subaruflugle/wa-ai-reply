package com.subaruflugle.waaireply

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.util.UUID

object Prefs {

    const val DEFAULT_ENDPOINT = "https://mo-ai-api.adhm60160.workers.dev"
    const val DEFAULT_MODEL = "@cf/mistralai/mistral-small-3.1-24b-instruct"

    data class Personality(val id: String, val label: String, val prompt: String)

    val PERSONALITIES = listOf(
        Personality("masry", "مصري خفيف", "رد بالمصري، خفيف وودود، جملة قصيرة."),
        Personality("short", "جاد ومختصر", "رد جاد ومختصر جدًا، من غير هزار ولا إيموجي."),
        Personality("fun", "ودود ومرح", "رد ودود ومرح، وإيموجي بسيط في الآخر."),
        Personality("formal", "رسمي", "رد رسمي مؤدب بالفصحى.")
    )

    val MODELS = listOf(
        "@cf/mistralai/mistral-small-3.1-24b-instruct" to "Mistral Small 3.1 - الأسرع",
        "@cf/zai-org/glm-4.7-flash" to "GLM 4.7 Flash",
        "@cf/google/gemma-4-26b-a4b-it" to "Gemma 4",
        "@cf/meta/llama-3.3-70b-instruct-fp8-fast" to "Llama 3.3 70B",
        "@cf/qwen/qwen3.8-27b" to "Qwen 3.8"
    )

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("wa_ai_reply", Context.MODE_PRIVATE)

    fun setupDone(c: Context): Boolean = sp(c).getBoolean("setupDone", false)
    fun setSetupDone(c: Context, v: Boolean) = sp(c).edit().putBoolean("setupDone", v).apply()

    fun personality(c: Context): Personality {
        val id = sp(c).getString("personality", PERSONALITIES[0].id) ?: PERSONALITIES[0].id
        return PERSONALITIES.firstOrNull { it.id == id } ?: PERSONALITIES[0]
    }

    fun setPersonality(c: Context, id: String) = sp(c).edit().putString("personality", id).apply()

    /** True only after setup is finished and the user turned auto reply on. */
    fun running(c: Context): Boolean = setupDone(c) && enabled(c)

    fun enabled(c: Context): Boolean = sp(c).getBoolean("enabled", false)
    fun setEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("enabled", v).apply()

    fun groups(c: Context): Boolean = sp(c).getBoolean("groups", true)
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

    /** Pause between two replies in the same chat, in seconds. */
    /** Chat fallback through accessibility: on unless he turns it off. */
    fun chatFallback(c: Context): Boolean = sp(c).getBoolean("chatFallback", true)
    fun setChatFallback(c: Context, v: Boolean) = sp(c).edit().putBoolean("chatFallback", v).apply()

    fun gapSeconds(c: Context): Int = sp(c).getInt("gapSeconds", 2)
    fun setGapSeconds(c: Context, v: Int) = sp(c).edit().putInt("gapSeconds", v).apply()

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

    // ---- diagnostics ----

    fun markListener(c: Context, v: Boolean) = sp(c).edit().putBoolean("listenerConnected", v).apply()
    fun listenerWasConnected(c: Context): Boolean = sp(c).getBoolean("listenerConnected", false)

    fun markService(c: Context, v: Boolean) = sp(c).edit().putBoolean("serviceRunning", v).apply()
    fun serviceRunning(c: Context): Boolean = sp(c).getBoolean("serviceRunning", false)

    fun markEvent(c: Context) = sp(c).edit().putLong("lastEvent", System.currentTimeMillis()).apply()
    fun lastEvent(c: Context): Long = sp(c).getLong("lastEvent", 0L)

    fun countNotification(c: Context, whatsapp: Boolean) {
        val e = sp(c).edit()
        e.putInt("seenTotal", sp(c).getInt("seenTotal", 0) + 1)
        if (whatsapp) e.putInt("seenWhatsapp", sp(c).getInt("seenWhatsapp", 0) + 1)
        e.apply()
    }

    fun seenTotal(c: Context): Int = sp(c).getInt("seenTotal", 0)
    fun seenWhatsapp(c: Context): Int = sp(c).getInt("seenWhatsapp", 0)
}
