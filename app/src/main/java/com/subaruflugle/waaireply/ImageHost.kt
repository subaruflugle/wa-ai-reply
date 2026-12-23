package com.subaruflugle.waaireply

import android.util.Base64
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

/**
 * Turns the picture the service drew into a short public link the contact can open.
 *
 * A WhatsApp reply sent from a notification can only carry text, so the picture itself
 * cannot travel through it: the app posts the JPEG to ntfy.sh as an attachment and puts
 * the returned link in the reply. Links stay up for about three hours, and WhatsApp keeps
 * the preview it already fetched in the chat.
 */
object ImageHost {

    private const val HOST = "https://ntfy.sh"
    private const val MAX_BYTES = 1_200_000
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"

    /** Returns a public image link, or null when the upload did not work. */
    fun upload(dataUrl: String): String? {
        val bytes = decode(dataUrl) ?: return null
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val topic = "waaireply" + random(12)
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(HOST + "/" + topic).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                // The reply waits for this link, so a slow host has to fail fast instead of
                // holding the answer back.
                connectTimeout = 8000
                readTimeout = 12000
                doOutput = true
                setRequestProperty("Content-Type", "image/jpeg")
                setRequestProperty("Filename", "image.jpg")
                setRequestProperty("X-Message", "image")
            }
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            if (code !in 200..299) return null
            val text = conn.inputStream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()
            val json = try {
                JSONObject(text)
            } catch (t: Throwable) {
                JSONObject()
            }
            val url = json.optJSONObject("attachment")?.optString("url").orEmpty().trim()
            if (url.startsWith("https://")) return url
            val id = json.optString("id").trim()
            if (id.isNotBlank()) return HOST + "/file/" + id + ".jpg"
            return null
        } catch (t: Throwable) {
            return null
        } finally {
            conn?.disconnect()
        }
    }

    private fun decode(dataUrl: String): ByteArray? = try {
        val comma = dataUrl.indexOf(',')
        if (comma <= 0) {
            null
        } else {
            Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
        }
    } catch (t: Throwable) {
        null
    }

    private fun random(length: Int): String {
        val rnd = SecureRandom()
        val out = StringBuilder(length)
        repeat(length) { out.append(ALPHABET[rnd.nextInt(ALPHABET.length)]) }
        return out.toString()
    }
}
