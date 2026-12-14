package de.adis.ai

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONObject

data class AndroidQaPreview(val step: Int, val totalSteps: Int, val image: ImageBitmap) {
    companion object {
        private const val MaxBytes = 160 * 1024

        fun decode(event: JSONObject): AndroidQaPreview? {
            val step = event.optInt("step", -1)
            val total = event.optInt("totalSteps", -1)
            if (total !in 0..8 || step !in 0..total) return null
            val jpeg = event.optString("jpeg")
            if (jpeg.length !in 8..((MaxBytes + 2) / 3 * 4)) return null
            val bytes = try { Base64.decode(jpeg, Base64.NO_WRAP) } catch (_: IllegalArgumentException) { return null }
            if (bytes.size !in 5..MaxBytes || bytes[0] != 0xff.toByte() || bytes[1] != 0xd8.toByte()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..384 || bounds.outHeight !in 1..640) return null
            val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() ?: return null
            return AndroidQaPreview(step, total, image)
        }
    }
}
