package com.lin.hippyagent.core.agent

import com.lin.hippyagent.core.agent.session.SessionStore
import com.lin.hippyagent.core.network.NetworkMonitor
import com.lin.hippyagent.core.network.OfflineMessageQueue
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 断网路径回归：prepareMessageContext 返回 null 时，收尾必须执行
 * （sessionContexts 清理、job 置空、状态退出 THINKING）。
 */
class AgentMessageLoopOfflineTest {

    @Test
    fun offlinePath_runsCleanupAndReturnsToIdle() = runTest {
        val sessionId = "session-offline"
        val agent = mockk<Agent>(relaxed = true)
        val contexts = ConcurrentHashMap<String, Agent.SessionContext>()
        val sessionContext = Agent.SessionContext()
        contexts[sessionId] = sessionContext
        val stateFlow = MutableStateFlow(
            AgentState(
                agentId = "agent-1",
                sessionStates = mapOf(
                    sessionId to SessionState(status = AgentStatus.THINKING, isThinking = true)
                )
            )
        )
        val sessionStore = mockk<SessionStore>(relaxed = true)

        every { agent.profile } returns mockk<AgentProfile>(relaxed = true)
        every { agent.sessionManager } returns null
        every { agent.sessionStore } returns sessionStore
        every { agent.channelManager } returns mockk(relaxed = true)
        every { agent.networkMonitor } returns mockk<NetworkMonitor> {
            every { isOnline() } returns false
        }
        every { agent.offlineMessageQueue } returns mockk<OfflineMessageQueue>(relaxed = true)
        every { agent.sessionContexts } returns contexts
        every { agent.getOrCreateSessionMutex(sessionId) } returns Mutex()
        every { agent.getOrCreateSessionContext(sessionId) } returns sessionContext
        every { agent._state } returns stateFlow
        every { agent.updateSessionState(any(), any()) } answers {
            val sid = firstArg<String>()
            val transform = secondArg<(SessionState) -> SessionState>()
            stateFlow.update { state ->
                state.copy(sessionStates = state.sessionStates + (sid to transform(state.getSessionState(sid))))
            }
        }
        coEvery { sessionStore.getSession(any()) } returns Result.success(null)
        coEvery { sessionStore.addMessage(any(), any(), any(), any(), any()) } returns
            Result.success(mockk(relaxed = true))

        val result = agent.doProcessMessage(sessionId, "channel-1", "hello")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is NetworkUnavailableException)
        // 收尾：会话上下文移除、job 置空、状态退出 THINKING 回 IDLE
        assertFalse("session context should be removed", contexts.containsKey(sessionId))
        assertNull(sessionContext.job)
        val state = stateFlow.value.getSessionState(sessionId)
        assertEquals(AgentStatus.IDLE, state.status)
        assertFalse(state.isThinking)
    }
}
