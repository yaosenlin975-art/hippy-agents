package com.lin.hippyagent.core.agent

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import timber.log.Timber

data class AgentMessage(
    val fromAgentId: String,
    val toAgentId: String,
    val content: String,
    val sessionId: String,
    val channelId: String,
    val timestamp: Long = System.currentTimeMillis()
)

/** 投递结果：让上层知道消息是「已交给回调」还是「只落缓冲」，避免静默丢失。 */
enum class MessageDeliveryStatus {
    DELIVERED_TO_CALLBACK,
    BUFFERED_ONLY
}

class AgentMessageRouter {
    private val _messageChannel = Channel<AgentMessage>(Channel.UNLIMITED)
    val messageFlow: Flow<AgentMessage> = _messageChannel.receiveAsFlow()

    // 强引用持有回调：弱引用会被 GC 回收，导致消息静默丢失；生命周期由 clearCallback() 显式结束。
    private var onMessageDelivered: ((AgentMessage) -> Unit)? = null

    private val atMentionRegex = Regex("@(\\w+)")

    private val messageBuffer = mutableListOf<AgentMessage>()

    fun setDeliveryCallback(callback: (AgentMessage) -> Unit) {
        onMessageDelivered = callback
    }

    /** 显式解除回调；解除后 routeMessage 返回 BUFFERED_ONLY，消息仍可从缓冲/Flow 取回。 */
    fun clearCallback() {
        onMessageDelivered = null
    }

    fun hasDeliveryCallback(): Boolean = onMessageDelivered != null

    fun routeMessage(
        fromAgentId: String,
        toAgentId: String,
        content: String,
        sessionId: String,
        channelId: String
    ): MessageDeliveryStatus {
        val message = AgentMessage(fromAgentId, toAgentId, content, sessionId, channelId)
        _messageChannel.trySend(message)
        synchronized(messageBuffer) { messageBuffer.add(message) }
        val callback = onMessageDelivered
        if (callback == null) {
            Timber.w("Message buffered without delivery callback: $fromAgentId -> $toAgentId")
            return MessageDeliveryStatus.BUFFERED_ONLY
        }
        return try {
            callback.invoke(message)
            Timber.i("Message routed: $fromAgentId -> $toAgentId")
            MessageDeliveryStatus.DELIVERED_TO_CALLBACK
        } catch (e: Exception) {
            // 回调异常不能吞掉消息：留在缓冲里，由 getMessagesForAgent/messageFlow 重放
            Timber.e(e, "Delivery callback failed, message kept in buffer: $fromAgentId -> $toAgentId")
            MessageDeliveryStatus.BUFFERED_ONLY
        }
    }

    fun parseAtMentions(content: String): List<String> {
        return atMentionRegex.findAll(content).map { it.groupValues[1] }.toList()
    }

    fun getMessagesForAgent(agentId: String): List<AgentMessage> {
        synchronized(messageBuffer) { return messageBuffer.filter { it.toAgentId == agentId } }
    }

    fun clearQueue() {
        synchronized(messageBuffer) { messageBuffer.clear() }
    }
}
