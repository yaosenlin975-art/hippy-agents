package com.lin.hippyagent.core.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** 手势结果等待的默认上限：超过即视为失败，避免调用方永久挂起。 */
internal const val DEFAULT_GESTURE_TIMEOUT_MS = 3_000L

/**
 * 带超时地等待一次手势派发结果。
 *
 * 系统在服务被回收、手势被输入系统丢弃等情况下不会回调 [AccessibilityService.GestureResultCallback]，
 * 裸 await 会让 interact()/PhoneAutomator 永久挂起；超时后返回 false 并结束等待。
 */
internal suspend fun awaitGestureResult(
    timeoutMs: Long = DEFAULT_GESTURE_TIMEOUT_MS,
    awaitResult: suspend () -> Boolean
): Boolean = withTimeoutOrNull(timeoutMs) { awaitResult() } ?: false

class PhoneControlAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "PhoneControlA11y"

        @Volatile
        var instance: PhoneControlAccessibilityService? = null
            private set

        var screenEventBus: ScreenEventBus? = null

        fun isRunning(): Boolean = instance != null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "PhoneControlAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        // 录制桥接（在转发 ScreenEventBus 之前）：经 Controller 转发到 BehaviorRecorder + bookmarkSession
        if (com.lin.hippyagent.core.behavior.BehaviorRecorder.uiState.value.isRecording) {
            runCatching {
                org.koin.core.context.GlobalContext.getOrNull()
                    ?.get<com.lin.hippyagent.core.behavior.BehaviorRecordingController>()
                    ?.onAccessibilityEvent(event)
            }
        }
        val screenEventBus = screenEventBus ?: return
        val screenEvent = when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                ScreenEvent.WindowChanged(
                    timestamp = event.eventTime,
                    packageName = event.packageName?.toString(),
                    className = event.className?.toString()
                )
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ->
                ScreenEvent.ContentChanged(
                    timestamp = event.eventTime,
                    packageName = event.packageName?.toString(),
                    changeTypes = detectChangeTypes(event)
                )
            AccessibilityEvent.TYPE_VIEW_CLICKED ->
                ScreenEvent.ViewClicked(
                    timestamp = event.eventTime,
                    packageName = event.packageName?.toString(),
                    viewId = event.source?.viewIdResourceName,
                    text = event.text?.firstOrNull()?.toString()
                )
            else -> return
        }
        screenEventBus.emit(screenEvent)
    }

    private fun detectChangeTypes(event: AccessibilityEvent): Set<String> {
        val types = mutableSetOf<String>()
        val changeTypes = event.contentChangeTypes
        if (changeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT != 0) {
            types.add("text")
        }
        if (changeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION != 0) {
            types.add("content_desc")
        }
        if (changeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE != 0) {
            types.add("subtree")
        }
        return types
    }

    override fun onInterrupt() {
        Log.w(TAG, "PhoneControlAccessibilityService interrupted")
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
        Log.i(TAG, "PhoneControlAccessibilityService destroyed")
    }

    fun getRootNode(): AccessibilityNodeInfo? {
        return rootInActiveWindow
    }

    fun executeGlobalAction(action: Int): Boolean {
        return performGlobalAction(action)
    }

    suspend fun awaitGesture(
        gesture: GestureDescription,
        timeoutMs: Long = DEFAULT_GESTURE_TIMEOUT_MS
    ): Boolean {
        return awaitGestureResult(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val accepted = callbackDispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                }, null)
                // 服务不可用/已中断时 dispatchGesture 同步返回 false 且不会回调，直接结束等待
                if (!accepted && cont.isActive) cont.resume(false)
            }
        }
    }

    private fun callbackDispatchGesture(
        gesture: GestureDescription,
        callback: GestureResultCallback,
        handler: android.os.Handler?
    ): Boolean {
        return super.dispatchGesture(gesture, callback, handler)
    }
}

