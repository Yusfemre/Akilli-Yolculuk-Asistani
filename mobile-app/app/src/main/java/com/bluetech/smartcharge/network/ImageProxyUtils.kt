package com.bluetech.smartcharge.network

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Base64
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream

/**
 * Tek geçişli Matrix dönüşümü, 640px net çözünürlük ve tam 32-bit ARGB_8888
 * renk çözme ile metin/kamera bulanıklığını ortadan kaldırır.
 */
object ImageProxyUtils {

    private const val MAX_UPLOAD_WIDTH = 640
    private const val JPEG_UPLOAD_QUALITY = 86

    fun imageProxyToJpegBytes(imageProxy: ImageProxy, mirrorFrontCamera: Boolean = true): ByteArray {
        val rawBitmap = imageProxy.toBitmap()
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees

        val rotatedWidth = if (rotationDegrees % 180 != 0) rawBitmap.height else rawBitmap.width
        val scale = if (rotatedWidth > MAX_UPLOAD_WIDTH) {
            MAX_UPLOAD_WIDTH.toFloat() / rotatedWidth.toFloat()
        } else {
            1f
        }

        val matrix = Matrix().apply {
            if (rotationDegrees != 0) {
                postRotate(rotationDegrees.toFloat())
            }
            val sx = if (mirrorFrontCamera) -scale else scale
            postScale(sx, scale)
        }

        val transformed = Bitmap.createBitmap(
            rawBitmap,
            0,
            0,
            rawBitmap.width,
            rawBitmap.height,
            matrix,
            true
        )
        if (transformed != rawBitmap) {
            rawBitmap.recycle()
        }

        val output = ByteArrayOutputStream(48_000)
        transformed.compress(Bitmap.CompressFormat.JPEG, JPEG_UPLOAD_QUALITY, output)
        transformed.recycle()
        return output.toByteArray()
    }

    fun decodeBase64ToBitmap(base64Jpeg: String): Bitmap? {
        if (base64Jpeg.isBlank()) return null
        return try {
            val decoded = Base64.decode(base64Jpeg, Base64.DEFAULT)
            val options = BitmapFactory.Options().apply {
                // Tam 32-bit keskin renk derinliği ve yoğunluk ölçekleme bulanıklığını kapatma
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
            }
            BitmapFactory.decodeByteArray(decoded, 0, decoded.size, options)
        } catch (_: Exception) {
            null
        }
    }
}
