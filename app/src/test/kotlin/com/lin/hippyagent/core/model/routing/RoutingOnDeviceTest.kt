package com.lin.hippyagent.core.model.routing

import com.lin.hippyagent.core.ondevice.EngineState
import com.lin.hippyagent.core.ondevice.OnDeviceModelManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingOnDeviceTest {

    private val config = RoutingConfig(
        lightModel = "lite",
        heavyModel = "pro",
        onDeviceModel = "gemma"
    )

    private fun manager(state: EngineState): OnDeviceModelManager {
        val manager = mockk<OnDeviceModelManager>(relaxed = true)
        every { manager.getEngineState("gemma") } returns state
        return manager
    }

    @Test
    fun `未配置端侧模型时委托原有 light heavy 路由`() = runTest {
        val decision = ModelRouter().selectModelWithOnDevice(
            message = "你好",
            config = config.copy(onDeviceModel = null)
        )
        assertEquals("lite", decision.selectedModel)
        assertTrue(decision.usedLightModel)
        assertFalse(decision.reasons.any { it.contains("B2") })
    }

    @Test
    fun `端侧模型就绪时走端侧`() = runTest {
        val decision = ModelRouter(onDeviceModelManager = manager(EngineState.LOADED))
            .selectModelWithOnDevice("你好", config)

        assertEquals("gemma", decision.selectedModel)
        assertTrue(decision.usedLightModel)
        assertFalse(decision.usedFallback)
        assertTrue(decision.reasons.first().contains("B2 端侧路由"))
    }

    @Test
    fun `端侧模型不可用时降级到云端 light`() = runTest {
        val decision = ModelRouter(onDeviceModelManager = null)
            .selectModelWithOnDevice("你好", config)

        assertEquals("lite", decision.selectedModel)
        assertTrue(decision.usedLightModel)
        assertTrue(decision.usedFallback)
        assertTrue(decision.reasons.first().contains("B2 端侧不可用"))
    }

    @Test
    fun `端侧未加载时同样降级到云端 light`() = runTest {
        val decision = ModelRouter(onDeviceModelManager = manager(EngineState.NOT_LOADED))
            .selectModelWithOnDevice("你好", config)

        assertEquals("lite", decision.selectedModel)
        assertTrue(decision.usedFallback)
    }

    @Test
    fun `含代码块时强制走云端并复用 light heavy 路由`() = runTest {
        val decision = ModelRouter(onDeviceModelManager = manager(EngineState.LOADED))
            .selectModelWithOnDevice("```a```", config)

        assertEquals("lite", decision.selectedModel)
        assertFalse(decision.reasons.any { it.contains("B2") })
    }

    @Test
    fun `UNCERTAIN 且无 LLM 路由器时安全降级到云端`() = runTest {
        val undecided = "中".repeat(400) + " API"
        val decision = ModelRouter(
            llmTaskRouter = null,
            onDeviceModelManager = manager(EngineState.LOADED)
        ).selectModelWithOnDevice(undecided, config)

        assertEquals("lite", decision.selectedModel)
        assertFalse(decision.reasons.any { it.contains("B2 端侧路由") })
    }

    @Test
    fun `UNCERTAIN 时由 LLM 路由器判为端侧且端侧就绪则走端侧`() = runTest {
        val undecided = "中".repeat(400) + " API"
        val llmRouter = LlmTaskRouter(
            modelClient = FakeModelClient { FakeModelClient.reply("ONDEVICE") },
            config = LlmTaskRouter.LlmTaskRouterConfig(routerModelName = "router")
        )
        val decision = ModelRouter(
            llmTaskRouter = llmRouter,
            onDeviceModelManager = manager(EngineState.LOADED)
        ).selectModelWithOnDevice(undecided, config)

        assertEquals("gemma", decision.selectedModel)
        assertTrue(decision.reasons.first().contains("B2 端侧路由"))
    }
}
