package com.xingyue.zhiyi.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.xingyue.zhiyi.core.Box
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * ML Kit 离线文字识别。中文模型同时覆盖拉丁字母，中英混排场景足够。
 * 需要日文/韩文时，另加 text-recognition-japanese / -korean 并切换 Options 即可。
 *
 * 每个 line 下取 elements 作为「词」。注意：拉丁文按空格分词，中文会把连续汉字
 * 当作一个 element——所以中文场景下点一下就是整句，这符合预期（单字释义意义不大）。
 */
class MlKitOcrEngine : OcrEngine {

    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    override suspend fun recognize(bitmap: Bitmap): List<OcrLine> =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    val lines = buildList {
                        result.textBlocks.forEach { block ->
                            block.lines.forEach { line ->
                                val lineBox = line.boundingBox ?: return@forEach
                                if (line.text.isBlank()) return@forEach

                                val words = line.elements.mapNotNull { element ->
                                    val eb = element.boundingBox ?: return@mapNotNull null
                                    val text = element.text.trim()
                                    if (text.isEmpty()) return@mapNotNull null
                                    OcrWord(
                                        text = text,
                                        box = Box(
                                            left = eb.left.toFloat(),
                                            top = eb.top.toFloat(),
                                            right = eb.right.toFloat(),
                                            bottom = eb.bottom.toFloat()
                                        )
                                    )
                                }

                                add(
                                    OcrLine(
                                        text = line.text,
                                        box = Box(
                                            left = lineBox.left.toFloat(),
                                            top = lineBox.top.toFloat(),
                                            right = lineBox.right.toFloat(),
                                            bottom = lineBox.bottom.toFloat()
                                        ),
                                        words = words
                                    )
                                )
                            }
                        }
                    }
                    if (cont.isActive) cont.resume(lines)
                }
                .addOnFailureListener { e ->
                    if (cont.isActive) cont.resumeWithException(e)
                }
        }

    fun close() {
        recognizer.close()
    }
}
