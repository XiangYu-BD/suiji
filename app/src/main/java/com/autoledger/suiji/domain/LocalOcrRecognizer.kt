package com.autoledger.suiji.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 纯端侧离线中英文 OCR（基于 ML Kit Bundled Chinese 模型，不依赖谷歌框架，不联网，零 API Key）。
 * 会按行的纵坐标对识别出的视觉块做排序并尽量合并同一水平行的左右文字（例如左侧商户名 + 右侧金额），
 * 方便银行账单列表截图的逐行解析。
 */
class LocalOcrRecognizer {

    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun extractTextLines(context: Context, imageUri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bitmap = decodeScaledBitmap(context, imageUri, maxShortSide = 1440, maxLongSide = 2880)
            val imgHeight = bitmap.height
            try {
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                val visionText = suspendCancellableCoroutine { cont ->
                    recognizer.process(inputImage)
                        .addOnSuccessListener { result ->
                            if (cont.isActive) cont.resume(result)
                        }
                        .addOnFailureListener { err ->
                            if (cont.isActive) cont.resumeWithException(err)
                        }
                }

                // 收集全部识别行，剔除顶部系统状态栏区域（时间/网速/5G/电量）并按屏幕从上到下排序，合并同一水平行
                val statusBarCutY = if (imgHeight >= 1000) (imgHeight * 0.045f).toInt() else 0
                val allLines = visionText.textBlocks
                    .flatMap { it.lines }
                    .filter { line ->
                        val t = line.text.trim()
                        if (t.isBlank()) return@filter false
                        val bottom = line.boundingBox?.bottom ?: Int.MAX_VALUE
                        if (statusBarCutY > 0 && bottom <= statusBarCutY) {
                            return@filter false
                        }
                        true
                    }

                if (allLines.isEmpty()) return@runCatching ""

                val sorted = allLines.sortedWith(
                    compareBy<com.google.mlkit.vision.text.Text.Line> { it.boundingBox?.centerY() ?: 0 }
                        .thenBy { it.boundingBox?.left ?: 0 }
                )

                val mergedRows = mutableListOf<MutableList<com.google.mlkit.vision.text.Text.Line>>()
                for (line in sorted) {
                    val box = line.boundingBox
                    val centerY = box?.centerY() ?: 0
                    val lineHeight = (box?.height() ?: 28).coerceAtLeast(18)
                    val lastRow = mergedRows.lastOrNull()
                    if (lastRow != null) {
                        val refBox = lastRow.first().boundingBox
                        val refCenterY = refBox?.centerY() ?: 0
                        val tolerance = (lineHeight * 0.55f).toInt().coerceAtLeast(14)
                        if (kotlin.math.abs(centerY - refCenterY) <= tolerance) {
                            lastRow.add(line)
                            continue
                        }
                    }
                    mergedRows.add(mutableListOf(line))
                }

                mergedRows.joinToString("\n") { row ->
                    row.sortedBy { it.boundingBox?.left ?: 0 }
                        .joinToString(" ") { it.text.trim() }
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    private fun decodeScaledBitmap(
        context: Context,
        uri: Uri,
        maxShortSide: Int,
        maxLongSide: Int
    ): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val origW = bounds.outWidth
        val origH = bounds.outHeight
        var sampleSize = 1
        if (origW > 0 && origH > 0) {
            val longest = maxOf(origW, origH)
            val shortest = minOf(origW, origH)
            while (longest / sampleSize > maxLongSide * 2 || shortest / sampleSize > maxShortSide * 2) {
                sampleSize *= 2
            }
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: error("无法读取所选图片")

        val w = decoded.width
        val h = decoded.height
        val longest = maxOf(w, h)
        val shortest = minOf(w, h)
        val scale = minOf(
            1f,
            maxLongSide.toFloat() / longest.toFloat(),
            maxShortSide.toFloat() / shortest.toFloat()
        )
        if (scale >= 0.99f) return decoded

        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (w * scale).toInt().coerceAtLeast(1),
            (h * scale).toInt().coerceAtLeast(1),
            true
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }
}
