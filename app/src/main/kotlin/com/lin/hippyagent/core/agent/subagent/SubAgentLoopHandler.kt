package com.lin.hippyagent.core.agent.subagent

import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.core.agent.session.SessionStore
import com.lin.hippyagent.core.agent.processMessageStream
import com.lin.hippyagent.core.agent.processMessage
import com.lin.hippyagent.core.task.HippyJobContext
import com.lin.hippyagent.core.task.HippyJobHandler
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

class SubAgentLoopHandler(
    private val agentFactory: AgentFactory,
    private val sessionStore: SessionStore
) : HippyJobHandler {

    override suspend fun execute(context: HippyJobContext): Map<String, Any> {
        val agentId = context.data["agent_id"] as? String
            ?: throw IllegalArgumentException("agent_id required")
        val prompt = context.data["prompt"] as? String
            ?: throw IllegalArgumentException("prompt required")
        val maxTurns = (context.data["max_turns"] as? Number)?.toInt() ?: 20
        val parentSessionId = context.data["parent_session_id"] as? String ?: ""

        val agent = agentFactory.getAgent(agentId)
        if (agent == null) {
            throw IllegalArgumentException("Agent not found: $agentId")
        }

        val subSessionId = if (parentSessionId.isNotEmpty()) {
            "subagent_${parentSessionId}_${context.id}"
        } else {
            "subagent_${context.id}"
        }

        Timber.d("SubAgentLoopHandler: starting agent=$agentId job=${context.id} session=$subSessionId maxTurns=$maxTurns")

        val result = SubAgentDenyListScope.run(
            agentId = agentId,
            current = agent::getToolDenyList,
            update = agent::setToolDenyList
        ) {
            agent.processMessage(subSessionId, "subagent", prompt)
        }

        runCatching { sessionStore.hideSession(subSessionId) }
            .onFailure { Timber.w(it, "SubAgentLoopHandler: failed to hide session $subSessionId") }

        return if (result.isSuccess) {
            mapOf("status" to "completed", "session_id" to subSessionId, "agent_id" to agentId)
        } else {
            val error = result.exceptionOrNull()?.message ?: "unknown error"
            Timber.w("SubAgentLoopHandler: agent=$agentId job=${context.id} failed: $error")
            mapOf("status" to "failed", "error" to error, "agent_id" to agentId)
        }
    }
}

/**
 * 子代理作用域内的工具禁用表。
 *
 * 进入时对父 Agent 当前生效的 deny list 取快照，叠加 [SubAgentOrchestrator.SUBAGENT_DISABLED_TOOLS]；
 * 退出时按快照逐项还原（而不是置空），profile 显式禁用的工具不会被子代理窗口抹掉。
 * 同一 agent 上的嵌套/并发子代理共享一份快照，计数归零才还原，避免后退出者把先进入者
 * 仍在使用的临时拦截一并撤掉。
 */
internal object SubAgentDenyListScope {
    private class Scope {
        var base: List<String>? = null
        var depth: Int = 0
    }

    private val scopes = ConcurrentHashMap<String, Scope>()

    suspend fun <T> run(
        agentId: String,
        current: () -> List<String>,
        update: (List<String>) -> Unit,
        block: suspend () -> T
    ): T {
        val scope = scopes.computeIfAbsent(agentId) { Scope() }
        synchronized(scope) {
            if (scope.depth == 0) {
                val base = current()
                scope.base = base
                update((base + SubAgentOrchestrator.SUBAGENT_DISABLED_TOOLS).distinct())
            }
            scope.depth++
        }
        try {
            return block()
        } finally {
            synchronized(scope) {
                scope.depth--
                if (scope.depth == 0) {
                    update(scope.base.orEmpty())
                    scopes.remove(agentId, scope)
                }
            }
        }
    }
}
