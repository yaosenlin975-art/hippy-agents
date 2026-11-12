package com.lin.hippyagent.core.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 工具禁用/白名单语义回归。
 *
 * 历史缺陷：AgentConfigViewModel.createAgent 把「禁用工具」传给 setAgentToolAccess（OWNER_ONLY 白名单），
 * 语义反向；且 AgentFactory 只在 disabledTools 非空时下发 deny，用户清空禁用项后旧规则不撤销。
 */
class ToolAccessControllerTest {

    private val controller = ToolAccessController()
    private val agent = "agent_test"
    private val ownerOnly = ToolOwnership.OWNER_ONLY
    private val system = ToolOwnership.SYSTEM

    @Test
    fun `deny 表命中的工具被拒绝，未命中的放行`() {
        controller.setAgentDenyList(agent, listOf("browser", "shell*"))

        assertFalse(controller.isAllowedByPolicy("browser", agent))
        assertFalse(controller.isAllowedByPolicy("shell_exec", agent))
        assertTrue(controller.isAllowedByPolicy("file_read", agent))
    }

    @Test
    fun `清空 deny 表后恢复允许（覆盖旧规则不再生效）`() {
        controller.setAgentDenyList(agent, listOf("browser"))
        assertFalse(controller.isAllowedByPolicy("browser", agent))

        controller.setAgentDenyList(agent, emptyList())
        assertTrue(controller.isAllowedByPolicy("browser", agent))
        assertTrue(controller.getAgentDenyList(agent).isEmpty())
    }

    @Test
    fun `OWNER_ONLY 是否可用取决于访问集，而不是禁用表`() {
        controller.setAgentDenyList(agent, listOf("browser"))
        assertFalse(
            "禁用项不应出现在访问集里",
            controller.isToolAccessible("browser", agent, ownerOnly)
        )
        assertTrue(
            "deny 只影响被禁用的工具，其它工具仍按访问集判断",
            controller.isToolAccessible("camera", agent, ownerOnly).not()
        )

        controller.setAgentToolAccess(agent, setOf("camera"))
        assertTrue(controller.isToolAccessible("camera", agent, ownerOnly))
        assertFalse(controller.isToolAccessible("browser", agent, ownerOnly))

        assertTrue("SYSTEM 工具不受 OWNER_ONLY 访问集影响", controller.isToolAccessible("weather", agent, system))
    }
}