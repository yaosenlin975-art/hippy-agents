package com.lin.hippyagent.core.agent

import android.content.Context
import com.lin.hippyagent.core.agent.session.SessionStore
import com.lin.hippyagent.core.channel.ChannelManager
import com.lin.hippyagent.core.memory.EmbeddingModel
import com.lin.hippyagent.core.memory.MemoryStore
import com.lin.hippyagent.core.model.ModelClient
import com.lin.hippyagent.core.tools.ToolRegistry
import com.lin.hippyagent.data.repository.AgentRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * AgentFactory 热路径：缓存命中不得再全量加载 profile；显式 reload 才重新读盘。
 */
class AgentFactoryCacheTest {

    private fun newFactory(
        repository: AgentRepository,
        loadCounter: AtomicInteger
    ): AgentFactory {
        every { repository.loadAgentProfiles() } answers {
            loadCounter.incrementAndGet()
            flowOf(emptyMap())
        }
        return AgentFactory(
            context = mockk<Context>(relaxed = true),
            repository = repository,
            modelClientProvider = { mockk<ModelClient>(relaxed = true) },
            toolRegistry = ToolRegistry(),
            memoryStore = mockk<MemoryStore>(relaxed = true),
            embeddingModel = mockk<EmbeddingModel>(relaxed = true),
            channelManager = mockk<ChannelManager>(relaxed = true),
            sessionStore = mockk<SessionStore>(relaxed = true),
            applicationScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        )
    }

    @Test
    fun getAgent_cacheHit_doesNotLoadProfiles() = runBlocking {
        val repository = mockk<AgentRepository>()
        val loadCounter = AtomicInteger(0)
        val factory = newFactory(repository, loadCounter)
        val cached = mockk<Agent>(relaxed = true)
        factory.agentInstances["agent-1"] = cached

        val result = factory.getAgent("agent-1")

        assertSame(cached, result)
        assertEquals("缓存命中路径 loadAgentProfiles 调用次数必须为 0", 0, loadCounter.get())
    }

    @Test
    fun getAgent_cacheMiss_loadsProfilesOnceAndReturnsNullForUnknown() = runBlocking {
        val repository = mockk<AgentRepository>()
        val loadCounter = AtomicInteger(0)
        val factory = newFactory(repository, loadCounter)

        val result = factory.getAgent("unknown")

        assertNull(result)
        assertEquals(1, loadCounter.get())
    }

    @Test
    fun reloadAgent_disabledProfile_removesCachedInstance() = runBlocking {
        val repository = mockk<AgentRepository>()
        val loadCounter = AtomicInteger(0)
        val factory = newFactory(repository, loadCounter)
        val cached = mockk<Agent>(relaxed = true)
        factory.agentInstances["agent-1"] = cached
        every { repository.loadAgentProfiles() } returns flowOf(
            mapOf("agent-1" to AgentProfile(agentId = "agent-1", enabled = false))
        )

        val result = factory.reloadAgent("agent-1")

        assertNull(result)
        assertTrue("禁用后实例必须从缓存移除", factory.getAllAgents().isEmpty())
        verify { cached.destroy() }
    }
}
