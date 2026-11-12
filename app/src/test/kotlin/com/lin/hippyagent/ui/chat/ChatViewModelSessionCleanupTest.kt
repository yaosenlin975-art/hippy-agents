package com.lin.hippyagent.ui.chat

import android.app.Application
import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.data.repository.AgentRepository
import com.lin.hippyagent.core.agent.session.Session
import com.lin.hippyagent.core.agent.session.SessionMessage
import com.lin.hippyagent.core.agent.session.SessionStore
import com.lin.hippyagent.core.agent.session.UnreadSummary
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * 回归测试（卡 f0e18a01）：
 * 1) 消息仍在加载（sessionPhase=LOADING）时退出，不得删除会话；
 * 2) 重复 initSession 3 次后，会话列表 collector 只保留 1 个；
 * 3) 加载完成且确实无消息时，仍允许清理空会话；
 * 4) 群聊会话（sid 即 groupId）不参与清理。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModelSessionCleanupTest {

    private lateinit var store: SessionStore
    private lateinit var vm: ChatViewModel
    private val activeSessionsCollectors = AtomicInteger(0)
    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        store = mockk(relaxed = true)
        val app = mockk<Application>(relaxed = true)
        every { app.cacheDir } returns java.io.File("build/tmp/test-cache").apply { mkdirs() }
        val factory = mockk<AgentFactory>(relaxed = true)
        // 不存在的 agent：跳过 agent.state / profiles 两个 collector，只验证会话列表 collector
        coEvery { factory.getAgent(any()) } returns null
        vm = ChatViewModel(
            context = app,
            sessionStore = store,
            agentFactory = factory,
            agentRepository = mockk<AgentRepository>(relaxed = true)
        )

        coEvery { store.getSession(any()) } returns Result.success(null)
        every { store.observeSessions() } answers {
            MutableStateFlow(emptyList<Session>())
                .onStart { activeSessionsCollectors.incrementAndGet() }
                .onCompletion { activeSessionsCollectors.decrementAndGet() }
        }
        every { store.observeUnreadSummary() } returns MutableStateFlow(
            UnreadSummary(totalUnreadCount = 0, hasMutedUnread = false, sessionBadges = emptyMap())
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `加载中调用 cleanupEmptySession 不触发 deleteSession`() = runBlocking {
        val sid = "session-loading"
        // 消息加载永不返回，模拟「异步加载完成前退出」
        coEvery { store.getMessages(any(), any(), any()) } coAnswers {
            CompletableDeferred<Result<List<SessionMessage>>>().await()
        }

        vm.initSession(sid, "agent-1")
        assertEquals(SessionPhase.LOADING, vm.uiState.value.sessionPhase)
        assertEquals(sid, vm.uiState.value.sessionId)

        vm.cleanupEmptySession()

        coVerify(exactly = 0) { store.deleteSession(any()) }
    }

    @Test
    fun `连续 initSession 3 次后会话 collector 只有 1 个`() = runBlocking {
        coEvery { store.getMessages(any(), any(), any()) } returns Result.success(emptyList())

        vm.initSession("session-a", "agent-1")
        vm.initSession("session-a", "agent-1")
        vm.initSession("session-a", "agent-1")
        mainDispatcher.scheduler.advanceUntilIdle()

        assertEquals("活跃 collector 应只有 1 个", 1, activeSessionsCollectors.get())
    }

    @Test
    fun `加载完成且无消息时仍会清理空会话`() = runBlocking {
        coEvery { store.getMessages(any(), any(), any()) } returns Result.success(emptyList())

        vm.initSession("session-empty", "agent-1")
        assertEquals(SessionPhase.READY, vm.uiState.value.sessionPhase)

        vm.cleanupEmptySession()

        coVerify(exactly = 1) { store.deleteSession("session-empty") }
    }

    @Test
    fun `群聊会话即使无用户消息也不清理`() = runBlocking {
        coEvery { store.getMessages(any(), any(), any()) } returns Result.success(emptyList())

        vm.initSession("group-1", "group")
        assertEquals(SessionPhase.READY, vm.uiState.value.sessionPhase)

        vm.cleanupEmptySession()

        coVerify(exactly = 0) { store.deleteSession(any()) }
    }

    @Test
    fun `有历史消息的会话不清理`() = runBlocking {
        val message = mockk<SessionMessage>(relaxed = true)
        coEvery { store.getMessages(any(), any(), any()) } returns Result.success(listOf(message))

        vm.initSession("session-history", "agent-1")

        vm.cleanupEmptySession()

        coVerify(exactly = 0) { store.deleteSession(any()) }
    }
}
