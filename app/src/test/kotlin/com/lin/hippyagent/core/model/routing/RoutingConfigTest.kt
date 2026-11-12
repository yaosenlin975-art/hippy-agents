package com.lin.hippyagent.core.model.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingConfigTest {

    private val lightEndpoint = ModelEndpointConfig(modelId = "lite", providerId = "p")
    private val heavyEndpoint = ModelEndpointConfig(modelId = "pro", providerId = "p")
    private val fallbackEndpoint = ModelEndpointConfig(modelId = "fb", providerId = "p")
    private val onDeviceEndpoint = ModelEndpointConfig(modelId = "gemma", providerId = "ondevice")

    private val config = ModelRoutingConfig(
        routing = RoutingConfig(
            lightModel = "lite",
            heavyModel = "pro",
            fallbackModel = "fb",
            onDeviceModel = "gemma",
            lightEndpoint = lightEndpoint,
            heavyEndpoint = heavyEndpoint,
            fallbackEndpoint = fallbackEndpoint,
            onDeviceEndpoint = onDeviceEndpoint,
            enabled = true
        )
    )

    @Test
    fun `按模型 id 解析对应 endpoint`() {
        assertEquals(lightEndpoint, config.resolveEndpoint("lite"))
        assertEquals(heavyEndpoint, config.resolveEndpoint("pro"))
        assertEquals(fallbackEndpoint, config.resolveEndpoint("fb"))
        assertEquals(onDeviceEndpoint, config.resolveEndpoint("gemma"))
    }

    @Test
    fun `未配置对应模型时返回 null`() {
        assertNull(config.resolveEndpoint("unknown"))
    }

    @Test
    fun `endpointOverrides 优先级高于预设端点`() {
        val override = ModelEndpointConfig(modelId = "lite", providerId = "override", maxTokens = 1024)
        val withOverride = config.copy(endpointOverrides = mapOf("lite" to override))
        assertEquals(override, withOverride.resolveEndpoint("lite"))
    }

    @Test
    fun `isEnabled 跟随 routing enabled`() {
        assertTrue(config.isEnabled)
        assertFalse(config.copy(routing = config.routing.copy(enabled = false)).isEnabled)
    }

    @Test
    fun `默认配置使用 qwen 双模型且开启路由`() {
        val defaults = ModelRoutingConfig()
        assertEquals("qwen-turbo", defaults.routing.lightModel)
        assertEquals("qwen-max", defaults.routing.heavyModel)
        assertTrue(defaults.isEnabled)
        assertNull(defaults.routing.onDeviceModel)
    }
}
