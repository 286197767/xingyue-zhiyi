package com.xingyue.zhiyi

import com.xingyue.zhiyi.core.Box
import com.xingyue.zhiyi.core.CoordinateMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 坐标映射是整条链路最易出错的地方，这里把三种典型情况钉死。
 * 这些测试不依赖 Android 框架，直接 ./gradlew test 就能跑。
 */
class CoordinateMapperTest {

    private val eps = 0.01f

    @Test
    fun `截图尺寸与屏幕一致时坐标原样返回`() {
        val mapper = CoordinateMapper(screenWidth = 1080, screenHeight = 2400, bitmapWidth = 1080, bitmapHeight = 2400)
        val mapped = mapper.map(Box(100f, 200f, 300f, 260f))

        assertEquals(100f, mapped.left, eps)
        assertEquals(200f, mapped.top, eps)
        assertEquals(300f, mapped.right, eps)
        assertEquals(260f, mapped.bottom, eps)
    }

    @Test
    fun `截图被缩小一半时坐标等比放大`() {
        val mapper = CoordinateMapper(screenWidth = 1080, screenHeight = 2400, bitmapWidth = 540, bitmapHeight = 1200)
        val mapped = mapper.map(Box(10f, 20f, 110f, 60f))

        assertEquals(2f, mapper.effectiveScale, eps)
        assertEquals(20f, mapped.left, eps)
        assertEquals(40f, mapped.top, eps)
        assertEquals(220f, mapped.right, eps)
        assertEquals(120f, mapped.bottom, eps)
    }

    @Test
    fun `宽高比不一致时等比缩放并居中补边`() {
        // 截图 1000x2000（1:2），屏幕 1080x2400（1:2.22）→ 按宽度贴合并垂直居中
        val mapper = CoordinateMapper(screenWidth = 1080, screenHeight = 2400, bitmapWidth = 1000, bitmapHeight = 2000)

        assertEquals(1.08f, mapper.effectiveScale, eps)

        val mapped = mapper.map(Box(0f, 0f, 1000f, 2000f))
        // 铺满宽度，高度 2160，上下各留 (2400-2160)/2 = 120
        assertEquals(0f, mapped.left, eps)
        assertEquals(1080f, mapped.right, eps)
        assertEquals(120f, mapped.top, eps)
        assertEquals(2280f, mapped.bottom, eps)
    }

    @Test
    fun `hitTest 命中面积最小的框`() {
        val big = Box(0f, 0f, 1000f, 1000f)
        val small = Box(100f, 100f, 200f, 160f)
        val mapper = CoordinateMapper(1000, 1000, 1000, 1000)
        val boxes = mapper.mapAll(listOf(big, small))

        assertEquals(1, mapper.hitTest(150f, 130f, boxes))
        assertEquals(-1, mapper.hitTest(900f, 900f, listOf(small)))
    }

    @Test
    fun `尺寸非法时抛出异常`() {
        val failed = runCatching { CoordinateMapper(0, 100, 10, 10) }.isFailure
        assertTrue(failed)
    }
}
