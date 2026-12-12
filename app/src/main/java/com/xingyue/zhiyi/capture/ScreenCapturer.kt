package com.xingyue.zhiyi.capture

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume

/**
 * 通过 MediaProjection 抓屏幕帧。
 *
 * 关键限制（Android 14 起）：**MediaProjection 的 token 是单次使用的**，
 * 一次授权只能 createVirtualDisplay 一次。所以这里把 VirtualDisplay 和 ImageReader
 * 缓存下来复用，之后每次截图只是「从同一个 ImageReader 取一帧」，
 * 不再重建显示——否则第二次截图就会拿到
 * "Reusing token: Throw exception due to invalid projection"。
 *
 * 复用还有个附带好处：省掉每次建显示的开销，截图从几百毫秒降到几十毫秒。
 */
class ScreenCapturer(
    private val projection: MediaProjection,
    private val width: Int,
    private val height: Int,
    private val densityDpi: Int
) {

    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 只有第一次真正创建，之后复用 */
    @Synchronized
    private fun ensureDisplay() {
        if (virtualDisplay != null && imageReader != null) return

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        val display = projection.createVirtualDisplay(
            "xingyue-capture",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler
        )

        imageReader = reader
        virtualDisplay = display
    }

    suspend fun capture(): Bitmap = withContext(Dispatchers.IO) {
        ensureDisplay()
        val reader = imageReader ?: throw IllegalStateException("截图通道未建立")

        nudgeDisplay()

        val image = withTimeout(CAPTURE_TIMEOUT_MS) { awaitFrame(reader) }
        try {
            imageToBitmap(image, width, height)
        } finally {
            image.close()
        }
    }

    /**
     * 强制让虚拟显示重新合成一帧。
     *
     * MediaProjection 的镜像是「有变化才输出」：画面完全静止时 SurfaceFlinger 不合成，
     * ImageReader 就不会有新帧。缓冲区被取空之后，再等回调就只能等到超时——
     * 这就是「时不时截不到图」的真正原因。
     *
     * 重新绑定一次 surface 会强制显示重新开始推送，代价几乎为零。
     * 个别 ROM 上 setSurface(null) 会报错，所以用 resize 兜底。
     */
    private fun nudgeDisplay() {
        val display = virtualDisplay ?: return
        val reader = imageReader ?: return

        val rebound = runCatching {
            display.surface = null
            display.surface = reader.surface
        }.isSuccess

        if (!rebound) {
            runCatching { display.resize(width + 1, height, densityDpi) }
            runCatching { display.resize(width, height, densityDpi) }
        }
    }

    /**
     * 取一帧。
     *
     * 必须先同步 acquire 一次：VirtualDisplay 会持续往 ImageReader 缓冲里推帧，
     * 而缓冲区满了之后新帧会被丢弃、不再触发 onImageAvailable 回调。
     * 如果只等回调，第二次截图就会一直等到超时——"时不时截不到"就是这么来的。
     */
    private suspend fun awaitFrame(reader: ImageReader): Image {
        reader.acquireLatestImage()?.let { return it }

        return suspendCancellableCoroutine { cont ->
            reader.setOnImageAvailableListener({ r ->
                val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                r.setOnImageAvailableListener(null, null)
                if (cont.isActive) cont.resume(image) else image.close()
            }, mainHandler)

            cont.invokeOnCancellation {
                reader.setOnImageAvailableListener(null, null)
            }
        }
    }

    private fun imageToBitmap(image: Image, targetWidth: Int, targetHeight: Int): Bitmap {
        val plane = image.planes[0]
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * targetWidth

        val rawWidth = targetWidth + rowPadding / pixelStride
        val raw = Bitmap.createBitmap(rawWidth, targetHeight, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(plane.buffer)

        return if (rawWidth == targetWidth) {
            raw
        } else {
            val cropped = Bitmap.createBitmap(raw, 0, 0, targetWidth, targetHeight)
            raw.recycle()
            cropped
        }
    }

    /** 服务销毁时调用，释放虚拟显示 */
    @Synchronized
    fun release() {
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        virtualDisplay = null
        imageReader = null
    }

    companion object {
        private const val CAPTURE_TIMEOUT_MS = 5_000L
    }
}
