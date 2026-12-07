package com.pigbibi.photocull.domain

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Android Bitmap helpers for dHash/color-histogram feature extraction and
 * numbered JPEG contact sheets sent to the Cloudflare Worker AI endpoint.
 */
object PhotoImageOps {
    data class ImageFeatures(
        val dhash: Long,
        val colorHist: FloatArray,
    )

    fun extractFeatures(resolver: ContentResolver, uri: Uri): ImageFeatures? {
        val bmp = decodeDownsampled(resolver, uri, maxEdge = 256) ?: return null
        return try {
            val gray9x8 = Bitmap.createScaledBitmap(bmp, 9, 8, true)
            val grayPixels = IntArray(72)
            val argb9x8 = IntArray(72)
            gray9x8.getPixels(argb9x8, 0, 9, 0, 0, 9, 8)
            if (gray9x8 !== bmp) gray9x8.recycle()
            for (i in argb9x8.indices) {
                val px = argb9x8[i]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                grayPixels[i] = (r * 299 + g * 587 + b * 114) / 1000
            }
            val dhash = BurstClusterer.computeDhashFromGrayscale9x8(grayPixels)

            val small64 = Bitmap.createScaledBitmap(bmp, 64, 64, true)
            val argb64 = IntArray(64 * 64)
            small64.getPixels(argb64, 0, 64, 0, 0, 64, 64)
            if (small64 !== bmp) small64.recycle()
            val hist = BurstClusterer.computeColorHistogramFromArgb(argb64)
            ImageFeatures(dhash = dhash, colorHist = hist)
        } finally {
            bmp.recycle()
        }
    }

    fun buildContactSheetBase64(
        resolver: ContentResolver,
        uris: List<Uri>,
        cellWidth: Int = 440,
        cellHeight: Int = 330,
        cols: Int = 2,
    ): String? {
        if (uris.isEmpty()) return null
        val effCols = max(1, min(cols, uris.size))
        val rows = ceil(uris.size.toDouble() / effCols).toInt()
        val pad = 12
        val sheetW = effCols * cellWidth + (effCols + 1) * pad
        val sheetH = rows * cellHeight + (rows + 1) * pad

        val sheet = Bitmap.createBitmap(sheetW, sheetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.rgb(20, 24, 30))

        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, 0, 0, 0) }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 26f
            isFakeBoldText = true
        }

        try {
            uris.forEachIndexed { idx, uri ->
                val r = idx / effCols
                val c = idx % effCols
                val x0 = pad + c * (cellWidth + pad)
                val y0 = pad + r * (cellHeight + pad)

                val tile = decodeDownsampled(resolver, uri, maxEdge = max(cellWidth, cellHeight))
                if (tile != null) {
                    val scale = min(
                        cellWidth.toFloat() / tile.width.toFloat(),
                        cellHeight.toFloat() / tile.height.toFloat(),
                    )
                    val drawW = tile.width * scale
                    val drawH = tile.height * scale
                    val left = x0 + (cellWidth - drawW) / 2f
                    val top = y0 + (cellHeight - drawH) / 2f
                    canvas.drawBitmap(tile, null, RectF(left, top, left + drawW, top + drawH), null)
                    tile.recycle()
                }

                val badge = RectF(x0 + 8f, y0 + 8f, x0 + 76f, y0 + 44f)
                canvas.drawRoundRect(badge, 8f, 8f, badgePaint)
                canvas.drawText("#${idx + 1}", x0 + 18f, y0 + 35f, textPaint)
            }

            val out = ByteArrayOutputStream()
            sheet.compress(Bitmap.CompressFormat.JPEG, 84, out)
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            sheet.recycle()
        }
    }

    private fun decodeDownsampled(resolver: ContentResolver, uri: Uri, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        val longest = max(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxEdge) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: return null

        val rotation = readExifRotationDegrees(resolver, uri)
        if (rotation == 0f) return raw

        val matrix = Matrix().apply { postRotate(rotation) }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    private fun readExifRotationDegrees(resolver: ContentResolver, uri: Uri): Float {
        return try {
            val orientation = resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } catch (_: Exception) {
            0f
        }
    }
}
