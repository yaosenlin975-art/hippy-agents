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

class RoutingModelRouterTest {

    private val config = RoutingConfig(
        lightModel = "lite",
        heavyModel = "pro",
        fallbackModel = "fb"
    )

    private fun registry(vararg available: String) = object : ProviderRegistry {
        override fun isModelAvailable(modelId: String): Boolean = modelId in available
    }

    @Test
    fun `简单消息走 light 模型`() {
        val decision = ModelRouter().selectModel("你好", config)
        assertEquals("lite", decision.selectedModel)
        assertTrue(decision.usedLightModel)
        assertFalse(decision.usedFallback)
    }

    @Test
    fun `复杂消息走 heavy 模型`() {
        val heavyMessage = "```a```\n```b```\n```c```"
        val decision = ModelRouter().selectModel(heavyMessage, config)
        assertEquals("pro", decision.selectedModel)
        assertFalse(decision.usedLightModel)
        assertTrue(decision.reasons.any { it.contains("代码块数量多") })
    }

    @Test
    fun `主模型不可用时降级到 fallback`() {
        val decision = ModelRouter(providerRegistry = registry("fb")).selectModel("你好", config)
        assertEquals("fb", decision.selectedModel)
        assertTrue(decision.usedFallback)
        assertTrue(decision.reasons.any { it.contains("fallback") })
    }

    @Test
    fun `主模型不可用且 fallback 也不可用时仍返回主模型`() {
        val decision = ModelRouter(providerRegistry = registry()).selectModel("你好", config)
        assertEquals("lite", decision.selectedModel)
        assertFalse(decision.usedFallback)
    }

    @Test
    fun `主模型不可用且未配置 fallback 时不降级`() {
        val noFallback = config.copy(fallbackModel = null)
        val decision = ModelRouter(providerRegistry = registry()).selectModel("你好", noFallback)
        assertEquals("lite", decision.selectedModel)
        assertFalse(decision.usedFallback)
    }

    @Test
    fun `主模型可用时不触发降级`() {
        val decision = ModelRouter(providerRegistry = registry("lite", "pro", "fb")).selectModel("你好", config)
        assertEquals("lite", decision.selectedModel)
        assertFalse(decision.usedFallback)
    }

    @Test
    fun `无 providerRegistry 时直接选主模型`() {
        val decision = ModelRouter(providerRegistry = null).selectModel("你好", config)
        assertEquals("lite", decision.selectedModel)
        assertFalse(decision.usedFallback)
    }

    @Test
    fun `enabled=false 时忽略复杂度强制 heavy 并记录原因`() {
        val decision = ModelRouter().selectModel("你好", config.copy(enabled = false))
        assertEquals("pro", decision.selectedModel)
        assertFalse(decision.usedLightModel)
        assertTrue(decision.reasons.any { it.contains("enabled=false") })
    }

    @Test
    fun `enabled 默认 true 时路由结果与原来一致`() {
        val decision = ModelRouter().selectModel("你好", config)
        assertEquals("lite", decision.selectedModel)
        assertTrue(decision.usedLightModel)
        assertFalse(decision.reasons.any { it.contains("enabled=false") })
    }

    @Test
    fun `enabled=false 且主模型不可用时仍走 fallback`() {
        val decision = ModelRouter(providerRegistry = registry("fb"))
            .selectModel("你好", config.copy(enabled = false))
        assertEquals("fb", decision.selectedModel)
        assertTrue(decision.usedFallback)
    }

    @Test
    fun `enabled=false 时跳过端侧路由并强制 heavy`() = runTest {
        val onDeviceConfig = config.copy(enabled = false, onDeviceModel = "gemma")
        val manager = mockk<OnDeviceModelManager>(relaxed = true)
        every { manager.getEngineState("gemma") } returns EngineState.LOADED

        val decision = ModelRouter(onDeviceModelManager = manager)
            .selectModelWithOnDevice("你好", onDeviceConfig)

        assertEquals("pro", decision.selectedModel)
        assertFalse(decision.usedLightModel)
        assertFalse(decision.reasons.any { it.contains("B2 端侧路由") })
    }

    @Test
    fun `hasTools 时对无工具能力的模型记录原因`() {
        val decision = ModelRouter().selectModel(
            "你好",
            config.copy(lightModel = "text-embedding-3"),
            hasTools = true
        )

        assertEquals("text-embedding-3", decision.selectedModel)
        assertTrue(decision.reasons.any { it.contains("未声明工具能力") })
    }

    @Test
    fun `hasMultimodal 时对无视觉能力的模型记录原因`() {
        val decision = ModelRouter().selectModel("你好", config, hasMultimodal = true)

        assertTrue(decision.reasons.any { it.contains("未声明视觉能力") })
    }

    @Test
    fun `端侧模型缺少工具能力时降级云端 light`() = runTest {
        val manager = mockk<OnDeviceModelManager>(relaxed = true)
        every { manager.getEngineState("whisper-large") } returns EngineState.LOADED

        val decision = ModelRouter(onDeviceModelManager = manager)
            .selectModelWithOnDevice(
                "你好",
                config.copy(onDeviceModel = "whisper-large"),
                hasTools = true
            )

        assertEquals("lite", decision.selectedModel)
        assertTrue(decision.usedFallback)
        assertTrue(decision.reasons.any { it.contains("未声明工具能力") })
    }

    @Test
    fun `端侧模型具备工具能力时继续走端侧`() = runTest {
        val manager = mockk<OnDeviceModelManager>(relaxed = true)
        every { manager.getEngineState("gemma") } returns EngineState.LOADED

        val decision = ModelRouter(onDeviceModelManager = manager)
            .selectModelWithOnDevice(
                "你好",
                config.copy(onDeviceModel = "gemma"),
                hasTools = true
            )

        assertEquals("gemma", decision.selectedModel)
        assertFalse(decision.usedFallback)
    }
}
