package com.subaruflugle.waaireply

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sign-up and sign-in against the same Worker the replies come from.
 *
 * The password is sent once over HTTPS and never stored on the phone: only the session
 * token the Worker returns is kept, and every reply request carries it.
 */
object AuthClient {

    sealed class Result {
        data class Ok(val username: String, val admin: Boolean) : Result()
        data class Fail(val message: String) : Result()
    }

    suspend fun signIn(context: Context, username: String, password: String): Result =
        submit(context, "/api/auth/login", username, password)

    suspend fun signUp(context: Context, username: String, password: String): Result =
        submit(context, "/api/auth/signup", username, password)

    private suspend fun submit(
        context: Context,
        path: String,
        username: String,
        password: String
    ): Result = withContext(Dispatchers.IO) {
        val base = Prefs.endpoint(context).trimEnd('/')
        val body = JSONObject().apply {
            put("username", username.trim())
            put("password", password)
        }.toString()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20000
                readTimeout = 30000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()
            val json = try {
                JSONObject(text)
            } catch (t: Throwable) {
                JSONObject()
            }
            if (code !in 200..299) {
                val message = json.optString("error").trim()
                return@withContext Result.Fail(if (message.isNotBlank()) message else "HTTP " + code)
            }
            val token = json.optString("token").trim()
            if (token.isBlank()) return@withContext Result.Fail("رد غير متوقع من الخدمة.")
            val user = json.optJSONObject("user")
            val name = user?.optString("username")?.trim().orEmpty().ifBlank { username.trim() }
            val admin = user?.optBoolean("admin", false) ?: false
            Prefs.setAuth(context, token, name, admin)
            Result.Ok(name, admin)
        } catch (t: Throwable) {
            Result.Fail(t.message ?: t.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }
}
