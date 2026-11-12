package com.lin.hippyagent.core.camera

/**
 * 相机采集到的一帧。
 *
 * 与 Android `Bitmap` / CameraX 解耦：[jpegBytes] 由帧源编码，推送链路只认这个结构，
 * 因此可以在没有摄像头与 Android runtime 的 JVM 单测里用假帧源驱动整条链路。
 */
data class CapturedFrame(
    val width: Int,
    val height: Int,
    val timestamp: Long,
    val jpegBytes: ByteArray,
)

/**
 * 可注入的相机帧源：真实实现走 CameraX（见 `ui/camera/CameraXFrameSource`），单测用假帧源。
 */
interface CameraFrameSource {
    fun start(onFrame: (CapturedFrame) -> Unit)
    fun stop()
}
