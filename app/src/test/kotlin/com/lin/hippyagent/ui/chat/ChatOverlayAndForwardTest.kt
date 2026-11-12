package com.lin.hippyagent.ui.chat

import android.app.Application
import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.core.agent.session.MessageRole
import com.lin.hippyagent.core.agent.session.Session
import com.lin.hippyagent.core.agent.session.SessionMessage
import com.lin.hippyagent.core.agent.session.SessionStore
import com.lin.hippyagent.core.agent.session.UnreadSummary
import com.lin.hippyagent.core.chat.ChatTurn
import com.lin.hippyagent.data.repository.AgentRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

/**
 * 回归测试（卡 2729c9f6）：
 * M29 最后一个 AgentTurn id 必须随 turns 追加重算，不能捕获首帧；
 * M36 窄切片 overlayStateFlow 对无关字段变更不发射；
 * M35 取消免费模型警告只关闭对话框并清空待发内容，不发送；
 * M31 转发消息后切到新会话，且 getMessages 只读一次。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatOverlayAndForwardTest {

    private lateinit var store: SessionStore
    private lateinit var vm: ChatViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        store = mockk(relaxed = true)
        val app = mockk<Application>(relaxed = true)
        every { app.cacheDir } returns java.io.File("build/tmp/test-cache").apply { mkdirs() }
        val factory = mockk<AgentFactory>(relaxed = true)
        // 不存在的 agent：转发在写状态后即返回，避免进入真实投递
        coEvery { factory.getAgent(any()) } returns null
        vm = ChatViewModel(
            context = app,
            sessionStore = store,
            agentFactory = factory,
            agentRepository = mockk<AgentRepository>(relaxed = true)
        )
        coEvery { store.getSession(any()) } returns Result.success(null)
        every { store.observeSessions() } returns MutableStateFlow(emptyList<Session>())
        every { store.observeUnreadSummary() } returns MutableStateFlow(
            UnreadSummary(totalUnreadCount = 0, hasMutedUnread = false, sessionBadges = emptyMap())
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `M29 追加 AgentTurn 后取到最新 id`() {
        val turns = listOf(
            ChatTurn.UserTurn(id = "u1", message = message("m1", "old")),
            ChatTurn.AgentTurn(id = "a1"),
            ChatTurn.AgentTurn(id = "a2")
        )
        assertEquals("a2", lastAgentTurnIdOf(turns))
        assertEquals("a3", lastAgentTurnIdOf(turns + ChatTurn.AgentTurn(id = "a3")))
    }

    @Test
    fun `M36 无关字段连续变更 12 次 overlay 只发射 1 次`() = runBlocking {
        val source = MutableStateFlow(ChatUiState())
        val emissions = mutableListOf<ChatOverlayState>()
        val job = launch(Dispatchers.Unconfined) {
            overlayStateFlow(source).collect { emissions.add(it) }
        }

        repeat(12) { i ->
            source.value = source.value.copy(
                isLoading = i % 2 == 0,
                messageQueueSize = i,
                sessionTitle = "title-$i",
                errorMessage = if (i % 3 == 0) "err-$i" else null
            )
        }
        assertEquals("无关字段变更 12 次后 overlay 只应发射初始值 1 次", 1, emissions.size)

        source.value = source.value.copy(autoDecidedMode = "AUTO", autoDecidedModeTurnId = "u1")
        assertEquals("相关字段变化必须向下游发射", 2, emissions.size)
        job.cancel()
    }

    @Test
    fun `M35 取消免费模型警告不发送且清空待发内容`() = runBlocking {
        vm._uiState.value = vm._uiState.value.copy(
            sessionPhase = SessionPhase.READY,
            sessionId = "s1",
            agentId = "a1",
            showFreeModelWarning = true,
            pendingSendText = "hi",
            pendingSendChips = emptyList()
        )

        vm.cancelFreeModelWarning()

        val state = vm.uiState.value
        assertFalse(state.showFreeModelWarning)
        assertNull(state.pendingSendText)
        assertFalse("取消路径不得进入发送流程", vm.hasDerivedTitle)
        coVerify(exactly = 0) { store.updateSessionTitle(any(), any()) }
        coVerify(exactly = 0) { store.addMessage(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `M35 确认免费模型警告发送一次`() = runBlocking {
        coEvery { store.updateSessionTitle(any(), any()) } returns Result.success(Unit)
        coEvery { store.getMessages(any(), any(), any()) } returns Result.success(emptyList())
        coEvery { store.addMessage(any(), any(), any(), any(), any()) } returns
            Result.success(message("m-created", "s1"))
        vm._uiState.value = vm._uiState.value.copy(
            sessionPhase = SessionPhase.READY,
            sessionId = "s1",
            agentId = "a1",
            showFreeModelWarning = true,
            pendingSendText = "hi",
            pendingSendChips = emptyList()
        )

        vm.dismissFreeModelWarning()

        val state = vm.uiState.value
        assertFalse(state.showFreeModelWarning)
        assertNull(state.pendingSendText)
        assertTrue("确认路径应真正进入发送流程", vm.hasDerivedTitle)
        coVerify(exactly = 1) { store.updateSessionTitle("s1", any()) }
    }

    @Test
    fun `M31 转发后切到新会话且 getMessages 只调用一次`() = runBlocking {
        val now = Instant.parse("2026-01-01T00:00:00Z")
        vm._uiState.value = vm._uiState.value.copy(
            sessionId = "old",
            agentId = "a1",
            turns = listOf(ChatTurn.UserTurn(id = "t1", message = message("m1", "old"))),
            selectedMessageIds = setOf("m1"),
            isMultiSelectMode = true
        )
        coEvery { store.createSession(any(), any(), any()) } returns Result.success(
            Session(id = "new-id", agentId = "a2", title = "forwarded", createdAt = now, lastUpdatedAt = now)
        )
        coEvery { store.getMessages(any(), any(), any()) } returns Result.success(emptyList())

        vm.forwardSelectedMessages("a2")

        assertEquals("new-id", vm.uiState.value.sessionId)
        assertEquals("a2", vm.uiState.value.agentId)
        assertEquals("new-id", vm.forwardedSessionId.value)
        coVerify(exactly = 1) { store.getMessages("new-id", any(), any()) }
    }

    private fun message(id: String, sessionId: String) = SessionMessage(
        id = id,
        sessionId = sessionId,
        role = MessageRole.USER,
        content = "hello",
        timestamp = Instant.parse("2026-01-01T00:00:00Z")
    )
}
