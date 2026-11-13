package com.lin.hippyagent.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置页（ToolApprovalsScreen/ToolSecurityScreen）落盘配置到执行闸门读取路径的 JVM 断言 */
class ToolSecuritySettingsTest {

    // ═══════════ 工具分类（真实注册工具名） ═══════════

    @Test
    fun fromToolName_mapsRegisteredTools() {
        assertEquals(ToolAccessCategory.FILE, ToolAccessCategory.fromToolName("read_file"))
        assertEquals(ToolAccessCategory.FILE, ToolAccessCategory.fromToolName("write_file"))
        assertEquals(ToolAccessCategory.FILE, ToolAccessCategory.fromToolName("edit_file"))
        assertEquals(ToolAccessCategory.SHELL, ToolAccessCategory.fromToolName("execute_shell"))
        assertEquals(ToolAccessCategory.SHELL, ToolAccessCategory.fromToolName("gradle_build"))
        assertEquals(ToolAccessCategory.NETWORK, ToolAccessCategory.fromToolName("web_fetch"))
        assertEquals(ToolAccessCategory.NETWORK, ToolAccessCategory.fromToolName("web_search"))
        assertEquals(ToolAccessCategory.NETWORK, ToolAccessCategory.fromToolName("browser"))
        assertEquals(ToolAccessCategory.SMS, ToolAccessCategory.fromToolName("sms_list"))
        assertEquals(ToolAccessCategory.SMS, ToolAccessCategory.fromToolName("sms_send"))
    }

    @Test
    fun fromToolName_prefixFallback() {
        assertEquals(ToolAccessCategory.SHELL, ToolAccessCategory.fromToolName("execute_custom_thing"))
        assertEquals(ToolAccessCategory.SMS, ToolAccessCategory.fromToolName("sms_forward"))
        assertEquals(ToolAccessCategory.NETWORK, ToolAccessCategory.fromToolName("web_archive"))
    }

    @Test
    fun fromToolName_uncategorizedToolsPassThrough() {
        assertNull(ToolAccessCategory.fromToolName("memory_search"))
        assertNull(ToolAccessCategory.fromToolName("get_current_time"))
        assertNull(ToolAccessCategory.fromToolName("tool_search"))
        assertNull(ToolAccessCategory.fromToolName("unknown_future_tool"))
        assertNull(ToolAccessCategory.fromToolName(""))
    }

    // ═══════════ 分类访问开关判定 ═══════════

    @Test
    fun blockingCategory_respectsToggles() {
        val settings = ToolSecuritySettings(
            policy = TOOL_POLICY_REQUIRE_APPROVAL,
            fileAccess = true, networkAccess = true,
            shellAccess = false, smsAccess = false,
        )
        assertNull(settings.blockingCategory("read_file"))
        assertNull(settings.blockingCategory("web_fetch"))
        assertEquals(ToolAccessCategory.SHELL, settings.blockingCategory("execute_shell"))
        assertEquals(ToolAccessCategory.SMS, settings.blockingCategory("sms_send"))

        val allOpen = settings.copy(shellAccess = true, smsAccess = true)
        assertNull(allOpen.blockingCategory("execute_shell"))
        assertNull(allOpen.blockingCategory("sms_list"))
    }

    @Test
    fun blockingCategory_fileAndNetwork() {
        val settings = ToolSecuritySettings(fileAccess = false, networkAccess = false)
        assertEquals(ToolAccessCategory.FILE, settings.blockingCategory("delete_file"))
        assertEquals(ToolAccessCategory.NETWORK, settings.blockingCategory("web_fetch"))
    }

    @Test
    fun blockingCategory_uncategorizedNeverBlocked() {
        val settings = ToolSecuritySettings(fileAccess = false, networkAccess = false, shellAccess = false, smsAccess = false)
        assertNull(settings.blockingCategory("memory_search"))
    }

    // ═══════════ 审批闸门 ═══════════

    @Test
    fun approvalRequired_defaultPolicyOn() {
        val cfg = ToolApprovalSettings()
        assertTrue(cfg.approvalRequired(TOOL_POLICY_REQUIRE_APPROVAL))
        assertFalse(cfg.approvalRequired(TOOL_POLICY_ALLOW_ALL))
        assertFalse(cfg.approvalRequired(TOOL_POLICY_DENY_ALL))
    }

    @Test
    fun approvalRequired_switchOffMeansNeverAsk() {
        val cfg = ToolApprovalSettings(requireApproval = false)
        assertFalse(cfg.approvalRequired(TOOL_POLICY_REQUIRE_APPROVAL))
    }

    @Test
    fun approvalTimeout_defaultMatchesLegacyHardcode() {
        // 旧实现硬编码 300s（TaskApprovalService node.timeoutSec=300 + withTimeoutOrNull 310s）
        assertEquals(300, DEFAULT_APPROVAL_TIMEOUT_SEC)
        assertEquals(300, ToolApprovalSettings().approvalTimeoutSec)
    }
}
