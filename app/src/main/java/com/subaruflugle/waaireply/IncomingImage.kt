package com.subaruflugle.waaireply

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.core.app.NotificationCompat
import java.io.ByteArrayOutputStream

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
        // The system already decoded this one for the notification, so it cannot be sampled
        // here; it is the smaller of the two copies WhatsApp posts.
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

    /**
     * Reads the picture at the size the model needs, not at the size it was taken. A full
     * phone camera picture decoded first and shrunk afterwards can run a small phone out of
     * memory, so the bounds are read first and only a sampled copy is decoded.
     */
    private fun read(context: Context, uri: Uri): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE)
            }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
        }
    } catch (t: Throwable) {
        null
    }

    /** The smallest power-of-two shrink that still leaves the longer side at or above maxSide. */
    private fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= maxSide) sample *= 2
        return sample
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
