package com.lin.hippyagent.core.agent.collaboration

import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.core.agent.processMessage
import com.lin.hippyagent.core.agent.session.MessageRole
import com.lin.hippyagent.core.agent.session.SessionStore
import com.lin.hippyagent.core.chat.ChatTurnConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Aggregates results from multiple agent executions into a unified summary.
 */
class ResultAggregator(
    private val agentFactory: AgentFactory,
    private val sessionStore: SessionStore
) {
    suspend fun aggregateResults(
        agentIds: List<String>,
        query: String,
        strategy: AggregationStrategy = AggregationStrategy.MERGE
    ): AggregatedResult = withContext(Dispatchers.Default) {
        val results = mutableListOf<AgentResult>()

        for (agentId in agentIds) {
            val agent = agentFactory.getAgent(agentId)
            if (agent == null) {
                results.add(AgentResult(agentId = agentId, success = false, error = "Agent not found: $agentId"))
                continue
            }

            try {
                val sessionId = "agg:${agentId}:${System.currentTimeMillis()}"
                val result = agent.processMessage(sessionId, "aggregate", query)
                results.add(AgentResult(
                    agentId = agentId,
                    success = result.isSuccess,
                    content = if (result.isSuccess) extractReply(sessionId) else "",
                    error = result.exceptionOrNull()?.message
                ))
            } catch (e: Exception) {
                results.add(AgentResult(agentId = agentId, success = false, error = e.message))
            }
        }

        val summary = when (strategy) {
            AggregationStrategy.MERGE -> mergeResults(results)
            AggregationStrategy.BEST -> selectBestResult(results)
            AggregationStrategy.CONSENSUS -> buildConsensus(results)
        }

        AggregatedResult(
            query = query,
            strategy = strategy,
            results = results,
            summary = summary,
            totalAgents = agentIds.size,
            successfulAgents = results.count { it.success }
        )
    }

    /**
     * Reads the final assistant reply of the given session from the store.
     * Agent.processMessage returns Result<Unit>; the actual reply is persisted
     * in the session store, so it must be fetched from there.
     */
    private suspend fun extractReply(sessionId: String): String {
        val messages = sessionStore.getMessages(sessionId).getOrDefault(emptyList())
        val lastAssistant = messages.lastOrNull { it.role == MessageRole.ASSISTANT } ?: return ""
        val (_, reply) = ChatTurnConverter.parseThinkingAndReply(lastAssistant.content)
        return reply.ifBlank { lastAssistant.content }
    }
}

enum class AggregationStrategy { MERGE, BEST, CONSENSUS }

data class AgentResult(
    val agentId: String,
    val success: Boolean,
    val content: String = "",
    val error: String? = null
)

data class AggregatedResult(
    val query: String,
    val strategy: AggregationStrategy,
    val results: List<AgentResult>,
    val summary: String,
    val totalAgents: Int,
    val successfulAgents: Int
) {
    val hasErrors: Boolean get() = results.any { !it.success }
    val successRate: Float get() = if (totalAgents > 0) successfulAgents.toFloat() / totalAgents else 0f
}

private fun mergeResults(results: List<AgentResult>): String {
    val successful = results.filter { it.success }
    if (successful.isEmpty()) return "No successful results from any agent."
    return successful.joinToString("\n\n") { agent ->
        "【${agent.agentId}】\n${agent.content.ifBlank { "（无回复内容）" }}"
    }
}

/**
 * BEST 的确定性选择：没有质量分数/耗时数据可依据，因此用「内容长度优先、agentId 字典序兜底」，
 * 保证同一组输入重复聚合得到同一结果（原先取 first()，实际取决于完成顺序，等价于随机）。
 * 需要真正的质量排序时应引入评分字段，届时替换本函数即可。
 */
internal fun selectBestResult(results: List<AgentResult>): String {
    val successful = results.filter { it.success }
    if (successful.isEmpty()) return "No successful results from any agent."
    val best = successful.maxWithOrNull(
        compareBy<AgentResult> { it.content.length }.thenByDescending { it.agentId }
    ) ?: successful.first()
    return "Best Result (from ${best.agentId}): ${best.content}"
}

private fun buildConsensus(results: List<AgentResult>): String {
    val successful = results.filter { it.success }
    if (successful.isEmpty()) return "No successful results from any agent."
    if (successful.size == 1) return successful.first().content
    return successful.joinToString("\n\n") { agent ->
        "【${agent.agentId}】\n${agent.content.ifBlank { "（无回复内容）" }}"
    }
}

