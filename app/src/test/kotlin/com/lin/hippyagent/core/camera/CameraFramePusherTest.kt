package com.lin.hippyagent.core.camera

import com.lin.hippyagent.core.accessibility.VisionFrameBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * 相机帧推送链路单测（卡 73c1aa28）：用假帧源在无摄像头环境驱动整条链路。
 */
class CameraFramePusherTest {

    private class FakeCameraFrameSource : CameraFrameSource {
        private var callback: ((CapturedFrame) -> Unit)? = null

        override fun start(onFrame: (CapturedFrame) -> Unit) {
            callback = onFrame
        }

        override fun stop() {
            callback = null
        }

        fun emit(frame: CapturedFrame) {
            callback?.invoke(frame)
        }
    }

    private fun frame(seq: Int) = CapturedFrame(
        width = 2,
        height = 2,
        timestamp = seq.toLong(),
        jpegBytes = byteArrayOf(seq.toByte()),
    )

    @Test
    fun `假帧源的帧被分发到下游 VisionFrameBuffer`() {
        val buffer = VisionFrameBuffer()
        val pusher = CameraFramePusher(downstream = { buffer })
        val source = FakeCameraFrameSource()
        source.start(pusher::onFrame)

        repeat(3) { source.emit(frame(it)) }

        assertEquals(0, pusher.pendingCount())
        val latest = buffer.getFrameClosestTo(Long.MAX_VALUE)
        assertNotNull("下游应收到帧", latest)
        assertEquals(2L, latest!!.timestamp)
        assertEquals(3, buffer.selectFramesForQuery("刚才的过程").size)
    }

    @Test
    fun `下游未就绪时不丢帧不崩且就绪后按序补发`() {
        var downstream: VisionFrameBuffer? = null
        val pusher = CameraFramePusher(downstream = { downstream })
        val source = FakeCameraFrameSource()
        source.start(pusher::onFrame)

        source.emit(frame(1))
        source.emit(frame(2))
        assertEquals("下游未就绪时应积压而非丢弃", 2, pusher.pendingCount())

        val buffer = VisionFrameBuffer()
        downstream = buffer
        source.emit(frame(3))

        assertEquals(0, pusher.pendingCount())
        val delivered = buffer.selectFramesForQuery("刚才发生了什么")
        assertEquals("积压帧应补发且不重复", 3, delivered.size)
        assertEquals(listOf(3L, 2L, 1L), delivered.map { it.timestamp })
    }

    @Test
    fun `积压超过容量时只丢最旧帧且不抛异常`() {
        var downstream: VisionFrameBuffer? = null
        val pusher = CameraFramePusher(downstream = { downstream }, maxPending = 2)
        val source = FakeCameraFrameSource()
        source.start(pusher::onFrame)

        repeat(4) { source.emit(frame(it + 1)) }
        assertEquals(2, pusher.pendingCount())

        val buffer = VisionFrameBuffer()
        downstream = buffer
        source.emit(frame(5))

        assertEquals(0, pusher.pendingCount())
        val delivered = buffer.selectFramesForQuery("刚才发生了什么")
        assertEquals(listOf(5L, 4L, 3L), delivered.map { it.timestamp })
    }
}
