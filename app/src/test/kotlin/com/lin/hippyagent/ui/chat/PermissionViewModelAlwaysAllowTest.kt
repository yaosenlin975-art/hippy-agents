package com.lin.hippyagent.ui.chat

import android.app.Application
import com.lin.hippyagent.core.accessibility.ActionApprover
import com.lin.hippyagent.core.accessibility.ApprovalRequest
import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.core.security.PermissionManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * 卡 03883fac：shell 审批「始终允许」必须把前缀规则传给 PermissionManager。
 *
 * - ViewModel state 暴露将写入的前缀（供审批弹窗展示），断言前缀正确；
 * - 点击「始终允许」时以原始命令调用 approveShellCommandAlways（前缀由
 *   PermissionManager 内的 ShellPermissionPlanner 派生并持久化）；
 * - opaque 命令不展示前缀（引擎判空、不写规则）。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PermissionViewModelAlwaysAllowTest {

    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun buildViewModel(permissionManager: PermissionManager): PermissionViewModel {
        val app = mockk<Application>(relaxed = true)
        val approver = mockk<ActionApprover>(relaxed = true)
        every { approver.pendingRequest } returns MutableStateFlow<ApprovalRequest?>(null)
        val factory = mockk<AgentFactory>(relaxed = true)
        coEvery { factory.getAgent(any()) } returns null
        return PermissionViewModel(
            actionApprover = approver,
            agentFactory = factory,
            permissionManager = permissionManager,
            application = app
        ).apply {
            deliveryScopeProvider = { CoroutineScope(mainDispatcher) }
        }
    }

    @Test
    fun `始终允许展示命令前缀并传给 PermissionManager`() = runBlocking {
        val manager = mockk<PermissionManager>(relaxed = true)
        coEvery { manager.approveShellCommandAlways(any()) } returns emptyList()
        val vm = buildViewModel(manager)

        vm.handlePermissionNeeded("git status --short")
        assertEquals("git status *", vm.uiState.value.pendingAlwaysAllowPrefix)

        vm.approvePermissionAlways("session-1", "agent-1")

        coVerify(exactly = 1) { manager.approveShellCommandAlways("git status --short") }
        assertNull(vm.uiState.value.pendingPermissionCommand)
    }

    @Test
    fun `opaque 命令不展示前缀但仍以原命令交给引擎判定`() = runBlocking {
        val manager = mockk<PermissionManager>(relaxed = true)
        coEvery { manager.approveShellCommandAlways(any()) } returns emptyList()
        val vm = buildViewModel(manager)

        vm.handlePermissionNeeded("echo \$(cat /etc/passwd)")
        assertNull(vm.uiState.value.pendingAlwaysAllowPrefix)

        vm.approvePermissionAlways("session-1", "agent-1")

        // 引擎对 opaque 命令返回空列表（不写规则）；调用点仍传原始命令，判定口径唯一。
        coVerify(exactly = 1) { manager.approveShellCommandAlways("echo \$(cat /etc/passwd)") }
    }

    @Test
    fun `自定义工具权限不展示 shell 前缀`() = runBlocking {
        val manager = mockk<PermissionManager>(relaxed = true)
        coEvery { manager.approveCustomToolPermission(any(), any()) } returns Unit
        val vm = buildViewModel(manager)

        vm.handlePermissionNeeded("CUSTOM_TOOL_PERM:DEVICE_ACCESS")

        assertNull(vm.uiState.value.pendingAlwaysAllowPrefix)
    }
}
