package com.lin.hippyagent.ui.camera

import android.content.Context
import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.lin.hippyagent.core.camera.CameraFrameSource
import com.lin.hippyagent.core.camera.CapturedFrame
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * CameraX 实现：绑定预览 + 图像分析，把每帧编码成 [CapturedFrame] 交给推送链路；
 * 预览位图按 [previewThrottleMs] 节流回调（避免逐帧刷新 UI）。
 */
class CameraXFrameSource(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val onPreviewFrame: (Bitmap) -> Unit,
    private val previewThrottleMs: Long = 500L,
) : CameraFrameSource {

    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val mainExecutor = ContextCompat.getMainExecutor(context)

    @Volatile
    private var cameraProvider: ProcessCameraProvider? = null

    @Volatile
    private var analysis: ImageAnalysis? = null

    @Volatile
    private var lastPreviewAt = 0L

    override fun start(onFrame: (CapturedFrame) -> Unit) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            runCatching {
                val provider = future.get()
                cameraProvider = provider

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                imageAnalysis.setAnalyzer(analysisExecutor) { proxy ->
                    proxy.use { frame ->
                        val bitmap = frame.toRgbaBitmap()
                        val now = System.currentTimeMillis()
                        onFrame(
                            CapturedFrame(
                                width = frame.width,
                                height = frame.height,
                                timestamp = now,
                                jpegBytes = bitmap.toJpeg(),
                            )
                        )
                        if (now - lastPreviewAt >= previewThrottleMs) {
                            lastPreviewAt = now
                            mainExecutor.execute { onPreviewFrame(bitmap) }
                        }
                    }
                }
                analysis = imageAnalysis

                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalysis,
                )
            }.onFailure { Timber.w(it, "CameraXFrameSource: 绑定相机失败") }
        }, mainExecutor)
    }

    override fun stop() {
        analysis?.clearAnalyzer()
        analysis = null
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        analysisExecutor.shutdown()
    }

    /** OUTPUT_IMAGE_FORMAT_RGBA_8888 下把 ImageProxy 的平面数据转成 Bitmap（含 rowStride 对齐裁剪）。 */
    private fun ImageProxy.toRgbaBitmap(): Bitmap {
        val plane = planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * width
        val paddedWidth = width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        return if (paddedWidth == width) padded else {
            Bitmap.createBitmap(padded, 0, 0, width, height).also { padded.recycle() }
        }
    }

    private fun Bitmap.toJpeg(quality: Int = 80): ByteArray {
        val out = ByteArrayOutputStream()
        compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }
}
