package com.subaruflugle.waaireply

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Finds the newest release on GitHub and hands its APK link to the phone.
 *
 * Nothing is downloaded inside the app any more: the link opens in Chrome (or the system
 * download manager), so the update is as fast as a normal browser download and the user
 * never has to browse to the repository.
 */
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
            val urls = HashMap<String, String>()
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (name.endsWith(".apk") && url.startsWith("https://github.com/")) urls[name] = url
            }
            val name = assetForThisPhone(urls.keys) ?: return null
            val url = urls[name] ?: return null
            return RequiredUpdate(tag, url)
        } catch (t: Throwable) {
            return null
        } finally {
            connection.disconnect()
        }
    }

    /** The smallest APK that fits this phone, so the download is quick. */
    private fun assetForThisPhone(names: Set<String>): String? {
        val abis = try {
            Build.SUPPORTED_ABIS
        } catch (t: Throwable) {
            emptyArray<String>()
        }
        if (abis.any { it == "arm64-v8a" } && names.contains("app-arm64-v8a-release.apk")) return "app-arm64-v8a-release.apk"
        if (abis.any { it == "armeabi-v7a" } && names.contains("app-armeabi-v7a-release.apk")) return "app-armeabi-v7a-release.apk"
        if (abis.any { it == "x86_64" } && names.contains("app-x86_64-release.apk")) return "app-x86_64-release.apk"
        if (names.contains("app-universal-release.apk")) return "app-universal-release.apk"
        return names.firstOrNull { it.endsWith(".apk") }
    }

    /**
     * Opens the APK link straight in the browser (Chrome), and falls back to the system
     * download manager when no browser can take it.
     */
    fun openDownload(context: Context, update: RequiredUpdate): Boolean {
        val uri = Uri.parse(update.downloadUrl)
        val view = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(view)
            return true
        } catch (t: Throwable) {
            // No browser installed: let the system download manager take the link.
        }
        return try {
            val request = DownloadManager.Request(uri)
                .setTitle("wa-ai-reply " + update.version)
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    "wa-ai-reply-" + update.version + ".apk"
                )
            }
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            true
        } catch (t: Throwable) {
            false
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
