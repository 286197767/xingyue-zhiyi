package com.xingyue.zhiyi.ocr

import com.xingyue.zhiyi.core.Box

/** 一个词（或中文里的一个连续片段）：文字 + 它在截图里的位置 */
data class OcrWord(
    val text: String,
    val box: Box
)

/**
 * 一行识别结果。
 * words 用于「点词查义」——没有词级坐标就只能整行翻译，点哪个字都分不出来。
 */
data class OcrLine(
    val text: String,
    val box: Box,
    val words: List<OcrWord> = emptyList()
)

interface OcrEngine {
    /**
     * 识别整张图里的文字，按行返回，每行附带词级坐标。
     * 实现需保证：不阻塞调用线程（内部切到 IO），失败抛异常由调用方处理。
     */
    suspend fun recognize(bitmap: android.graphics.Bitmap): List<OcrLine>
}
