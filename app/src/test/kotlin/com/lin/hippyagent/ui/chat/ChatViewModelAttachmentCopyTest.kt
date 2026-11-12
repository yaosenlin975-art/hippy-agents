package com.lin.hippyagent.ui.chat

import android.app.Application
import android.content.ContentResolver
import com.lin.hippyagent.core.agent.Agent
import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.core.agent.session.SessionStore
import com.lin.hippyagent.data.repository.AgentRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * 回归测试（卡 196cdbe1）：附件拷贝必须在 IO 线程完成。
 * 旧实现直接在 viewModelScope（主线程）里做 contentResolver 读取与文件写。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModelAttachmentCopyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `附件拷贝在 IO 线程执行并落盘`() = runBlocking {
        val uri = mockk<android.net.Uri>()
        every { uri.scheme } returns "file"
        every { uri.path } returns "/tmp/photo.jpg"
        mockkStatic(android.net.Uri::class)
        every { android.net.Uri.parse(any()) } returns uri

        val app = mockk<Application>(relaxed = true)
        every { app.cacheDir } returns tmp.newFolder("cache")
        val resolver = mockk<ContentResolver>()
        val readThread = AtomicReference<String>("")
        every { app.contentResolver } returns resolver
        every { resolver.openInputStream(any()) } answers {
            readThread.set(Thread.currentThread().name)
            ByteArrayInputStream("hello-attachment".toByteArray())
        }

        val workspace = tmp.newFolder("workspace")
        val agent = mockk<Agent>(relaxed = true)
        every { agent.workspaceDir } returns workspace
        val factory = mockk<AgentFactory>(relaxed = true)
        coEvery { factory.getAgent(any()) } returns agent

        val vm = ChatViewModel(
            context = app,
            sessionStore = mockk<SessionStore>(relaxed = true),
            agentFactory = factory,
            agentRepository = mockk<AgentRepository>(relaxed = true)
        )

        val (path, imagePath) = vm.copyAttachmentToWorkspace(
            content = "",
            attachedFileUri = "file:///tmp/photo.jpg",
            agentId = "agent-1"
        )

        val copied = File(path)
        assertTrue("附件应写入 agent 工作区", copied.exists())
        assertEquals("hello-attachment", copied.readText())
        assertEquals("jpg 应作为图片返回", path, imagePath)
        assertNotEquals(
            "读流不应发生在调用线程（主线程）",
            Thread.currentThread().name,
            readThread.get()
        )
    }
}
