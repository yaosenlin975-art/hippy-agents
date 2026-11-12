package com.lin.hippyagent.core.accessibility

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed class ScreenEvent {
    abstract val timestamp: Long
    abstract val packageName: String?

    @Serializable
    @SerialName("window_changed")
    data class WindowChanged(
        override val timestamp: Long,
        override val packageName: String?,
        val className: String? = null
    ) : ScreenEvent()

    @Serializable
    @SerialName("content_changed")
    data class ContentChanged(
        override val timestamp: Long,
        override val packageName: String?,
        val changeTypes: Set<String> = emptySet()
    ) : ScreenEvent()

    @Serializable
    @SerialName("view_clicked")
    data class ViewClicked(
        override val timestamp: Long,
        override val packageName: String?,
        val viewId: String? = null,
        val text: String? = null
    ) : ScreenEvent()
}

class ScreenEventBus(
    /**
     * 单调时钟（毫秒）。事件自带的 timestamp 来自 AccessibilityEvent.eventTime（uptimeMillis），
     * 与墙钟 System.currentTimeMillis() 混用会让裁剪条件恒真、检索恒空，因此这里独立维护单调时间。
     * 注入以便单测复算，生产默认 elapsedRealtime。
     */
    private val elapsedMs: () -> Long = { android.os.SystemClock.elapsedRealtime() }
) {
    companion object {
        private const val RETENTION_MS = 60_000L
        private const val MAX_BUFFER_SIZE = 200
    }

    private val _events = MutableSharedFlow<ScreenEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<ScreenEvent> = _events.asSharedFlow()

    private data class BufferedEvent(val event: ScreenEvent, val receivedAtElapsedMs: Long)

    private val eventBuffer = ArrayDeque<BufferedEvent>()
    private val bufferLock = Any()

    fun emit(event: ScreenEvent) {
        _events.tryEmit(event)
        synchronized(bufferLock) {
            val now = elapsedMs()
            eventBuffer.addLast(BufferedEvent(event, now))
            eventBuffer.removeAll { now - it.receivedAtElapsedMs > RETENTION_MS }
            while (eventBuffer.size > MAX_BUFFER_SIZE) {
                eventBuffer.removeFirst()
            }
        }
    }

    /** 当前单调时钟读数，供调用方作为 [getRecentEvents] 的时间基准。 */
    fun currentElapsedMs(): Long = elapsedMs()

    fun getRecentEvents(sinceElapsedMs: Long): List<ScreenEvent> {
        synchronized(bufferLock) {
            return eventBuffer.filter { it.receivedAtElapsedMs >= sinceElapsedMs }.map { it.event }
        }
    }

    fun clear() {
        synchronized(bufferLock) {
            eventBuffer.clear()
        }
    }
}
