package com.lin.hippyagent.core.acp

import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.core.agent.processMessage
import com.lin.hippyagent.core.agent.session.MessageRole
import com.lin.hippyagent.core.agent.session.SessionStore
import com.lin.hippyagent.data.repository.AgentRepository

/**
 * ACP 服务端的本地智能体桥接：agent/list 读真实智能体配置，
 * agent/chat 走与聊天页相同的 Agent 执行链路并返回落库的助手回复。
 */
class LocalAcpAgentRunner(
    private val agentRepository: AgentRepository,
    private val agentFactory: AgentFactory,
    private val sessionStore: SessionStore
) {

    fun agents(): List<AcpAgentInfo> = agentRepository.getProfilesSnapshot().values.map { profile ->
        AcpAgentInfo(
            agentId = profile.agentId,
            name = profile.name.ifBlank { profile.agentId },
            enabled = profile.enabled
        )
    }

    suspend fun chat(agentId: String, message: String): Result<String> = runCatching {
        val session = sessionStore.createSession(agentId, title = message.take(TITLE_MAX_LENGTH)).getOrThrow()
        val agent = agentFactory.getAgent(agentId)
            ?: throw IllegalStateException("Agent 未启用或不存在: $agentId")

        agent.processMessage(session.id, CHANNEL_ID, message).getOrThrow()

        sessionStore.getMessages(session.id).getOrThrow()
            .lastOrNull { it.role == MessageRole.ASSISTANT && it.content.isNotBlank() }
            ?.content
            ?: throw IllegalStateException("智能体未返回内容")
    }

    companion object {
        const val CHANNEL_ID = "acp"
        private const val TITLE_MAX_LENGTH = 30
    }
}
