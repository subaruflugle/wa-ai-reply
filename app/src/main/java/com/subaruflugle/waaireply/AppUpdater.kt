package com.subaruflugle.waaireply

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks public GitHub Releases and downloads the universal APK when a newer version exists. */
object AppUpdater {
    private const val RELEASE_API = "https://api.github.com/repos/subaruflugle/wa-ai-reply/releases/latest"
    private const val USER_AGENT = "wa-ai-reply-android"

    data class RequiredUpdate(val version: String, val downloadUrl: String)

    fun findRequiredUpdate(context: Context): RequiredUpdate? {
        val connection = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            if (connection.responseCode !in 200..299) return null
            val json = connection.inputStream.bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
            if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
            val tag = json.optString("tag_name").trim().removePrefix("v")
            val current = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
            if (tag.isBlank() || compareVersions(tag, current) <= 0) return null

            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                if (asset.optString("name") == "app-universal-release.apk") {
                    val url = asset.optString("browser_download_url")
                    if (url.startsWith("https://github.com/")) return RequiredUpdate(tag, url)
                }
            }
            return null
        } finally {
            connection.disconnect()
        }
    }

    fun downloadAndVerify(
        context: Context,
        update: RequiredUpdate,
        onProgress: (Int) -> Unit
    ): File {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(directory, "required-update.apk")
        val connection = (URL(update.downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("تعذر تنزيل التحديث: HTTP ${connection.responseCode}")
            }
            val length = connection.contentLengthLong
            connection.inputStream.use { input ->
                apk.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        if (length > 0) onProgress(((downloaded * 100) / length).toInt().coerceIn(0, 100))
                    }
                }
            }
        } catch (t: Throwable) {
            apk.delete()
            throw t
        } finally {
            connection.disconnect()
        }

        if (apk.length() < 500_000L) {
            apk.delete()
            throw IllegalStateException("ملف التحديث الذي تم تنزيله غير مكتمل")
        }
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
        if (info == null || info.packageName != context.packageName) {
            apk.delete()
            throw IllegalStateException("ملف التحديث لا يخص هذا التطبيق")
        }
        val current = context.packageManager.getPackageInfo(context.packageName, 0)
        val newCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        val currentCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) current.longVersionCode else current.versionCode.toLong()
        if (newCode <= currentCode) {
            apk.delete()
            throw IllegalStateException("نسخة التحديث ليست أحدث من النسخة المثبتة")
        }
        return apk
    }

    fun installerIntent(context: Context, apk: File): Intent {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            apk
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun compareVersions(first: String, second: String): Int {
        val a = first.split('.', '-', '+').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val b = second.removePrefix("v").split('.', '-', '+').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrElse(i) { 0 }
            val right = b.getOrElse(i) { 0 }
            if (left != right) return left.compareTo(right)
        }
        return 0
    }
}
