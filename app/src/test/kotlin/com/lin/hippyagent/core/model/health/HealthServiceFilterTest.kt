package com.lin.hippyagent.core.model.health

import com.lin.hippyagent.core.model.ModelProvider
import com.lin.hippyagent.core.storage.SecureStorage
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class HealthServiceFilterTest {

    @Test
    fun `密钥只存在 SecureStorage 的供应商不被过滤`() {
        val storage = mockk<SecureStorage>()
        every { storage.getApiKey("cloud") } returns "sk-from-secure-storage"
        every { storage.getApiKey("empty") } returns null
        every { storage.getApiKey("virtual") } returns "k"
        every { storage.getApiKey("off") } returns "k"
        every { storage.getApiKey("inline") } returns null

        val providers = listOf(
            ModelProvider(id = "cloud", name = "Cloud", baseUrl = "https://api.x.com", apiKey = ""),
            ModelProvider(id = "empty", name = "Empty", baseUrl = "https://api.y.com", apiKey = ""),
            ModelProvider(id = "virtual", name = "Virtual", baseUrl = "https://api.z.com", apiKey = "k", isVirtual = true),
            ModelProvider(id = "off", name = "Off", baseUrl = "https://a.b", apiKey = "k", enabled = false),
            ModelProvider(id = "inline", name = "Inline", baseUrl = "https://a.c", apiKey = "k")
        )

        val ids = eligibleProviders(providers, storage).map { it.id }

        assertEquals(listOf("cloud", "inline"), ids)
    }

    @Test
    fun `baseUrl 已含 v1 时不重复拼接`() {
        assertEquals("https://api.x.com/v1/models", modelsEndpoint("https://api.x.com"))
        assertEquals("https://api.x.com/v1/models", modelsEndpoint("https://api.x.com/"))
        assertEquals("https://api.x.com/v1/models", modelsEndpoint("https://api.x.com/v1"))
        assertEquals("https://api.x.com/v1/models", modelsEndpoint("https://api.x.com/v1/"))
    }
}
