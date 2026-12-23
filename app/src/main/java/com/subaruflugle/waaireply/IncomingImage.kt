package com.subaruflugle.waaireply

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.core.app.NotificationCompat
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Pulls the picture a contact sent out of its WhatsApp notification, so the model can
 * look at it and the app can send back an edited version.
 *
 * WhatsApp puts the photo in the notification only when it shows a preview of it; when
 * there is nothing to read this returns null and the reply goes ahead as text.
 */
object IncomingImage {

    private const val MAX_SIDE = 1024
    private const val QUALITY = 82

    /** The picture as a data URL the Worker accepts, or null when the notification has none. */
    fun dataUrl(context: Context, notification: Notification): String? {
        val bitmap = picture(context, notification) ?: return null
        return try {
            val scaled = scale(bitmap)
            val bytes = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, bytes)
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
            val data = bytes.toByteArray()
            if (data.isEmpty()) null else "data:image/jpeg;base64," + Base64.encodeToString(data, Base64.NO_WRAP)
        } catch (t: Throwable) {
            null
        }
    }

    private fun picture(context: Context, notification: Notification): Bitmap? {
        val extras = notification.extras ?: return null
        val direct = try {
            @Suppress("DEPRECATION")
            extras.getParcelable<Bitmap>(Notification.EXTRA_PICTURE)
        } catch (t: Throwable) {
            null
        }
        if (direct != null && direct.width > 16 && direct.height > 16) return direct

        val style = try {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        } catch (t: Throwable) {
            null
        }
        val messages = style?.messages ?: return null
        for (message in messages.asReversed()) {
            val uri: Uri = message.dataUri ?: continue
            val bitmap = read(context, uri) ?: continue
            return bitmap
        }
        return null
    }

    private fun read(context: Context, uri: Uri): Bitmap? = try {
        val stream: InputStream? = context.contentResolver.openInputStream(uri)
        stream?.use { BitmapFactory.decodeStream(it) }
    } catch (t: Throwable) {
        null
    }

    private fun scale(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_SIDE) return bitmap
        val ratio = MAX_SIDE.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }
}
