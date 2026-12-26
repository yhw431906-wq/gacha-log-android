package com.gachalog.app.core.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * 抽卡历史截图本地预处理器：
 * 1. 普通截图：按长边上限 1920px 等比缩放并 JPEG 压缩；
 * 2. 超长截图（如小黑盒一图流/抽卡长图，高宽比 > 2.6）：
 *    自动按纵向切片（带 12% 上下重叠防文字裁断）拆分为多张高清分片，避免整张缩成糊图。
 */
object VisionImagePreprocessor {

    private const val MAX_NORMAL_EDGE = 1920
    private const val MAX_SLICE_WIDTH = 1280
    private const val MAX_SLICE_HEIGHT = 2000
    private const val LONG_IMAGE_RATIO = 2.6f
    private const val OVERLAP_PX = 160
    private const val JPEG_QUALITY = 85

    suspend fun prepareBase64SlicesFromUri(
        context: Context,
        uri: Uri
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("无法读取所选图片文件")
            prepareBase64SlicesFromBytes(rawBytes)
        }
    }

    internal fun prepareBase64SlicesFromBytes(rawBytes: ByteArray): List<String> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) {
            error("图片格式无效或无法解码")
        }

        val isLongVertical = srcH.toFloat() / srcW.toFloat() > LONG_IMAGE_RATIO && srcH > MAX_SLICE_HEIGHT
        val targetWidthCap = if (isLongVertical) MAX_SLICE_WIDTH else MAX_NORMAL_EDGE
        val sampleSize = calculateInSampleSize(srcW, srcH, targetWidthCap, if (isLongVertical) Int.MAX_VALUE else MAX_NORMAL_EDGE)

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            ?: error("图片解码失败")

        return try {
            if (!isLongVertical) {
                val scaled = scaleDownIfNeeded(decoded, MAX_NORMAL_EDGE)
                try {
                    listOf(encodeBitmapToBase64(scaled))
                } finally {
                    if (scaled !== decoded) scaled.recycle()
                }
            } else {
                sliceLongBitmap(decoded)
            }
        } finally {
            decoded.recycle()
        }
    }

    private fun sliceLongBitmap(source: Bitmap): List<String> {
        val widthScale = if (source.width > MAX_SLICE_WIDTH) {
            MAX_SLICE_WIDTH.toFloat() / source.width.toFloat()
        } else {
            1f
        }
        val working = if (widthScale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                MAX_SLICE_WIDTH,
                max(1, (source.height * widthScale).toInt()),
                true
            )
        } else {
            source
        }

        val slices = mutableListOf<String>()
        try {
            val totalH = working.height
            val step = MAX_SLICE_HEIGHT - OVERLAP_PX
            var y = 0
            while (y < totalH) {
                val sliceH = min(MAX_SLICE_HEIGHT, totalH - y)
                val crop = Bitmap.createBitmap(working, 0, y, working.width, sliceH)
                try {
                    slices.add(encodeBitmapToBase64(crop))
                } finally {
                    crop.recycle()
                }
                if (y + sliceH >= totalH) break
                y += step
                // 安全上限：单张超长图最多切 8 片，避免意外消耗过多 Token
                if (slices.size >= 8) break
            }
        } finally {
            if (working !== source) working.recycle()
        }
        return slices
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / longest.toFloat()
        val dstW = max(1, (bitmap.width * ratio).toInt())
        val dstH = max(1, (bitmap.height * ratio).toInt())
        return Bitmap.createScaledBitmap(bitmap, dstW, dstH, true)
    }

    private fun encodeBitmapToBase64(bitmap: Bitmap): String {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun calculateInSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        while (srcW / (inSampleSize * 2) >= reqW && srcH / (inSampleSize * 2) >= reqH) {
            inSampleSize *= 2
        }
        return max(1, inSampleSize)
    }
}
