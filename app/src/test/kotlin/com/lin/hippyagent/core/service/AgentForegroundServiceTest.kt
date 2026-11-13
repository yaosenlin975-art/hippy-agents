package com.lin.hippyagent.core.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 前台服务回归（M26）：stop 不再走 startService；粘性重启的空 intent 必须先补 startForeground。
 *
 * 决策已抽为纯函数 resolveStartCommand，可 JVM 直接断言；
 * Service / Notification 在 JVM 单测里是 android.jar 桩，跑不起来，
 * 源码级断言防的是「修好之后又被改回去」。
 */
class AgentForegroundServiceTest {

    private val source: String = listOf(
        File("src/main/kotlin/com/lin/hippyagent/core/service/AgentForegroundService.kt"),
        File("app/src/main/kotlin/com/lin/hippyagent/core/service/AgentForegroundService.kt")
    ).first { it.isFile }.readText()

    // ---- 纯函数断言：resolveStartCommand ----

    @Test
    fun `粘性重启 null intent 计划为补前台且 STICKY`() {
        val plan = AgentForegroundService.resolveStartCommand(null, hasAgentId = false)
        assertTrue("null intent（粘性重启）必须补 startForeground", plan.ensureForeground)
        assertTrue("null intent（粘性重启）必须返回 START_STICKY", plan.returnSticky)
    }

    @Test
    fun `ACTION_STOP 不补前台`() {
        val plan = AgentForegroundService.resolveStartCommand(AgentForegroundService.ACTION_STOP, hasAgentId = false)
        assertFalse("ACTION_STOP 不应补 startForeground", plan.ensureForeground)
        assertFalse("ACTION_STOP 应返回 START_NOT_STICKY", plan.returnSticky)
    }

    @Test
    fun `ACTION_START 有 agentId 补前台且 STICKY`() {
        val plan = AgentForegroundService.resolveStartCommand(AgentForegroundService.ACTION_START, hasAgentId = true)
        assertTrue(plan.ensureForeground)
        assertTrue(plan.returnSticky)
    }

    @Test
    fun `ACTION_START 缺 agentId 不补前台且 NOT_STICKY`() {
        val plan = AgentForegroundService.resolveStartCommand(AgentForegroundService.ACTION_START, hasAgentId = false)
        assertFalse("缺 agentId 无法运行，不应补前台", plan.ensureForeground)
        assertFalse("缺 agentId 应返回 START_NOT_STICKY", plan.returnSticky)
    }

    @Test
    fun `ACTION_REFRESH_NOTIFICATION 经 startForegroundService 进来必须补前台`() {
        val plan = AgentForegroundService.resolveStartCommand(
            AgentForegroundService.ACTION_REFRESH_NOTIFICATION,
            hasAgentId = false
        )
        assertTrue(plan.ensureForeground)
        assertFalse(plan.returnSticky)
    }

    @Test
    fun `未知 action 不补前台维持 STICKY`() {
        val plan = AgentForegroundService.resolveStartCommand("com.example.UNKNOWN", hasAgentId = false)
        assertFalse(plan.ensureForeground)
        assertTrue(plan.returnSticky)
    }

    // ---- 源码级断言：防回退 ----

    @Test
    fun `stop 使用 stopService 而不是 startService`() {
        val stopBody = source.substringAfter("fun stop(context: Context)").substringBefore("fun toggle")
        assertTrue("stop() 应调用 stopService", stopBody.contains("context.stopService"))
        assertFalse("stop() 不应调用 startService", stopBody.contains("context.startService"))
    }

    @Test
    fun `onStartCommand 消费 resolveStartCommand 计划`() {
        val onStart = source.substringAfter("override fun onStartCommand").substringBefore("override fun onBind")
        assertTrue(
            "onStartCommand 必须经 resolveStartCommand 决策",
            onStart.contains("resolveStartCommand(")
        )
        val guardIdx = onStart.indexOf("if (plan.ensureForeground)")
        val foregroundIdx = onStart.indexOf("startForeground(NOTIFICATION_ID")
        assertTrue("必须有 plan.ensureForeground 守卫", guardIdx >= 0)
        assertTrue(
            "补前台必须在 plan.ensureForeground 守卫之内（粘性重启空 intent 也走这条路）",
            foregroundIdx > guardIdx
        )
        assertTrue(
            "返回值必须由 plan.returnSticky 决定",
            onStart.contains("if (plan.returnSticky) START_STICKY else START_NOT_STICKY")
        )
    }
}
