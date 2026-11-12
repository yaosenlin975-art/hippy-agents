package com.lin.hippyagent.core.camera

import com.lin.hippyagent.core.accessibility.FrameData
import com.lin.hippyagent.core.accessibility.VisionFrameBuffer
import timber.log.Timber

/**
 * 相机帧推送链路：把 [CameraFrameSource] 产出的帧送进下游 [VisionFrameBuffer]。
 *
 * - 下游可用时立即下发；
 * - 下游未就绪（[downstream] 返回 null，例如 DI 尚未注入或感知会话未启动）时先落 [pending]，
 *   下游就绪后按序补发，不丢帧、不抛异常；仅当积压超过 [maxPending] 时丢弃最旧帧并记日志。
 */
class CameraFramePusher(
    private val downstream: () -> VisionFrameBuffer?,
    private val maxPending: Int = 30,
) {

    private val pending = ArrayDeque<CapturedFrame>()

    /** 当前尚未下发的积压帧数（单测可观测）。 */
    fun pendingCount(): Int = synchronized(pending) { pending.size }

    /** 帧源回调入口。 */
    fun onFrame(frame: CapturedFrame) {
        synchronized(pending) {
            val buffer = downstream()
            if (buffer == null) {
                pending.addLast(frame)
                while (pending.size > maxPending) {
                    pending.removeFirst()
                    Timber.w("CameraFramePusher: pending 超过 %d，丢弃最旧帧", maxPending)
                }
                return
            }
            while (pending.isNotEmpty()) {
                buffer.offer(pending.removeFirst().toFrameData())
            }
            buffer.offer(frame.toFrameData())
        }
    }

    private fun CapturedFrame.toFrameData(): FrameData = FrameData(
        timestamp = timestamp,
        jpegBytes = jpegBytes,
        width = width,
        height = height,
    )
}
