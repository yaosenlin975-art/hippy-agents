package com.lin.hippyagent.core.agent

import com.lin.hippyagent.core.model.TokenUsage
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

/**
 * AgentStreamProcessor.processMessageStream 同一会话 mutex 竞争回归测试（WS-20）。
 *
 * 旧实现 tryLock() 失败时抛 IllegalStateException（"Session ... busy"），
 * 且 finally 块无条件调用 sessionMutex.unlock()——若异常被外层 catch 捕获，
 * 会对从未持有的 mutex 调用 unlock() 抛 "Mutex is not locked" 崩溃。
 *
 * 修复后：tryLock 失败改为挂起排队等待锁释放（不再抛异常），
 * 并用标志位记录是否持锁，finally 仅在实际持锁时 unlock()。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AgentStreamMutexQueueingTest {

    private fun agentWithMutex(mutex: Mutex): Agent {
        val agent = mockk<Agent>(relaxed = true)
        // relaxed mock 会给 sessionContexts 生成一个假的 storage，取值返回 Object，
        // 导致 processMessageStream 的 finally 里 sessionContexts[id] 强转 SessionContext 抛
        // ClassCastException。这里换成真实 map，并让 getOrCreateSessionContext 共用同一份存储。
        val contexts = ConcurrentHashMap<String, Agent.SessionContext>()
        every { agent.getOrCreateSessionMutex(any()) } returns mutex
        every { agent.sessionContexts } returns contexts
        every { agent.getOrCreateSessionContext(any()) } answers {
            contexts.getOrPut(invocation.args[0] as String) { Agent.SessionContext(mutex = mutex) }
        }
        // 同理，relaxed mock 的 MutableStateFlow.value 也是 Object，finally 里读状态会 CCE。
        every { agent._state } returns MutableStateFlow(AgentState(agentId = "agent-test"))
        every { agent._tokenUsage } returns MutableStateFlow(TokenUsage())
        // 与 mutex 排队无关的旁路：memoryExtractor 为 null 时 triggerMemoryExtraction 直接返回，
        // 否则 relaxed mock 会造出假 scope 并在 launch 时抛 ClassCastException。
        every { agent.memoryExtractor } returns null
        return agent
    }

    @Test
    fun busySession_queuesInsteadOfThrowingIllegalStateException() = runTest {
        val mutex = Mutex()
        val agent = agentWithMutex(mutex)

        // 模拟同一会话已有请求在处理（tryLock 将失败）
        mutex.lock()

        val collectJob = launch {
            // 旧实现：这里会立刻抛 IllegalStateException
            // 新实现：挂起排队等待锁释放
            agent.processMessageStream("s1", "console", "hello").collect { }
        }
        runCurrent()

        assertTrue("busy 会话应排队等待而不是抛异常", collectJob.isActive)
        assertTrue("排队期间 mutex 应仍被占用", mutex.isLocked)

        // 前一个处理完成，释放锁 → 排队中的消息继续执行
        mutex.unlock()
        advanceUntilIdle()

        assertFalse("锁释放后排队任务应完成", collectJob.isActive)
        assertFalse("流程结束后 mutex 应已被 finally 释放", mutex.isLocked)
    }

    @Test
    fun idleSession_completesAndReleasesMutexInFinally() = runTest {
        val mutex = Mutex()
        val agent = agentWithMutex(mutex)

        agent.processMessageStream("s1", "console", "hello").collect { }
        advanceUntilIdle()

        assertFalse("单条消息正常处理后 mutex 应已释放", mutex.isLocked)
    }
}
