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
 * look at it and the app can send back an edited version of that same picture.
 *
 * WhatsApp puts the photo in the notification only when it shows a preview of it; when
 * there is nothing to read this returns null and the reply goes ahead as text.
 */
object IncomingImage {

    /** The reading copy the chat model sees, and the smaller copy the editing model takes. */
    class Photo(
        val dataUrl: String,
        val editDataUrl: String,
        val editWidth: Int,
        val editHeight: Int
    )

    private const val MAX_SIDE = 1024      // the vision model reads this one
    private const val EDIT_MAX_SIDE = 500  // the editing model takes input pictures under 512x512
    private const val QUALITY = 82

    /** The picture, encoded for both the chat model and the editing model, or null when there is none. */
    fun photo(context: Context, notification: Notification): Photo? {
        val source = picture(context, notification) ?: return null
        try {
            val seen = scale(source, MAX_SIDE)
            val edit = scale(source, EDIT_MAX_SIDE)
            try {
                val seenUrl = encode(seen) ?: return null
                val editUrl = encode(edit) ?: seenUrl
                return Photo(seenUrl, editUrl, edit.width, edit.height)
            } finally {
                if (seen !== source) seen.recycle()
                if (edit !== source && edit !== seen) edit.recycle()
            }
        } catch (t: Throwable) {
            return null
        } finally {
            source.recycle()
        }
    }

    private fun encode(bitmap: Bitmap): String? = try {
        val bytes = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, bytes)
        val data = bytes.toByteArray()
        if (data.isEmpty()) null else "data:image/jpeg;base64," + Base64.encodeToString(data, Base64.NO_WRAP)
    } catch (t: Throwable) {
        null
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

    private fun scale(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val ratio = maxSide.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }
}
