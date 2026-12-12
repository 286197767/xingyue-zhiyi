package com.xingyue.zhiyi.core

/**
 * 把「截图像素坐标」换算成「屏幕像素坐标」，以及反向换算。
 *
 * 这是整条链路里最容易出错的一环：截图的分辨率不一定等于屏幕分辨率
 * （系统可能缩放、可能有虚拟导航栏差异、可能横屏），而覆盖层是按屏幕像素铺满的。
 * 所以这里统一用等比缩放 + 居中补边，保证译文和原文对得上，且永不变形。
 */
class CoordinateMapper(
    private val screenWidth: Int,
    private val screenHeight: Int,
    val bitmapWidth: Int,
    val bitmapHeight: Int
) {
    private val scale: Float
    private val offsetX: Float
    private val offsetY: Float

    init {
        require(screenWidth > 0 && screenHeight > 0) { "屏幕尺寸必须为正：${screenWidth}x${screenHeight}" }
        require(bitmapWidth > 0 && bitmapHeight > 0) { "截图尺寸必须为正：${bitmapWidth}x${bitmapHeight}" }

        val scaleX = screenWidth.toFloat() / bitmapWidth
        val scaleY = screenHeight.toFloat() / bitmapHeight
        scale = minOf(scaleX, scaleY)
        offsetX = (screenWidth - bitmapWidth * scale) / 2f
        offsetY = (screenHeight - bitmapHeight * scale) / 2f
    }

    val effectiveScale: Float get() = scale

    /** 截图坐标 → 屏幕坐标 */
    fun map(box: Box): Box = Box(
        left = box.left * scale + offsetX,
        top = box.top * scale + offsetY,
        right = box.right * scale + offsetX,
        bottom = box.bottom * scale + offsetY
    )

    fun mapAll(boxes: List<Box>): List<Box> = boxes.map(::map)

    /**
     * 屏幕坐标 → 截图坐标。框选时用户在屏幕上拖了一个矩形，
     * 要在截图上按这个矩形裁切，就得用这个反向换算。
     */
    fun unmap(screenBox: Box): Box = Box(
        left = (screenBox.left - offsetX) / scale,
        top = (screenBox.top - offsetY) / scale,
        right = (screenBox.right - offsetX) / scale,
        bottom = (screenBox.bottom - offsetY) / scale
    )

    /** 找出屏幕坐标命中哪个框，多个命中取面积最小的（最贴合） */
    fun hitTest(screenX: Float, screenY: Float, screenBoxes: List<Box>): Int {
        var bestIndex = -1
        var bestArea = Float.MAX_VALUE
        screenBoxes.forEachIndexed { index, box ->
            if (box.contains(screenX, screenY)) {
                val area = box.area
                if (area < bestArea) {
                    bestArea = area
                    bestIndex = index
                }
            }
        }
        return bestIndex
    }
}
