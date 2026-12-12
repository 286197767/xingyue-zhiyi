package com.xingyue.zhiyi.core

/**
 * 与平台无关的矩形框，坐标单位是像素。
 * 刻意不用 android.graphics.Rect，好让它能在纯 JVM 单元测试里跑。
 */
data class Box(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val area: Float get() = width * height

    fun contains(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom

    fun contains(other: Box): Boolean =
        other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom

    /** 两个框的并集，用来把同一行的碎片框合并 */
    fun union(other: Box): Box = Box(
        left = minOf(left, other.left),
        top = minOf(top, other.top),
        right = maxOf(right, other.right),
        bottom = maxOf(bottom, other.bottom)
    )

    /** 交集，没有交集返回 null */
    fun intersect(other: Box): Box? {
        val l = maxOf(left, other.left)
        val t = maxOf(top, other.top)
        val r = minOf(right, other.right)
        val b = minOf(bottom, other.bottom)
        return if (l <= r && t <= b) Box(l, t, r, b) else null
    }

    /**
     * 词与词的"命中区域"稍微放大一点。
     * 手指点击精度有限，严格按 bbox 判定会经常点不中。
     */
    fun inflate(dx: Float, dy: Float): Box =
        Box(left - dx, top - dy, right + dx, bottom + dy)

    fun isEmpty(): Boolean = width <= 0f || height <= 0f

    /** 整体平移，裁切后用得上：把「相对裁切图」的坐标还原成「相对原图」 */
    fun offset(dx: Float, dy: Float): Box =
        Box(left + dx, top + dy, right + dx, bottom + dy)

    /** 限制在图片范围内，避免裁切时越界 */
    fun clampTo(maxWidth: Float, maxHeight: Float): Box = Box(
        left.coerceIn(0f, maxWidth),
        top.coerceIn(0f, maxHeight),
        right.coerceIn(0f, maxWidth),
        bottom.coerceIn(0f, maxHeight)
    )
}
