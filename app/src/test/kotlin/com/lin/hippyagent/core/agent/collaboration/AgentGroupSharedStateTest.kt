package com.lin.hippyagent.core.agent.collaboration

import android.content.Context
import com.lin.hippyagent.core.agent.session.GroupDao
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors

/**
 * 群聊共享状态并发：分组注册原子性 + 仲裁占位原子性。
 */
class AgentGroupSharedStateTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newRegistry(): GroupRegistry {
        val dao = mockk<GroupDao>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        every { context.filesDir } returns tempFolder.newFolder("files-${System.nanoTime()}")
        return GroupRegistry(dao, context)
    }

    @Test
    fun addAgentToGroup_concurrentTenRegistrations_noneLost() = runBlocking {
        val registry = newRegistry()
        registry.createGroup("group-1", "Group", emptyList())

        (1..10).map { index ->
            async(Dispatchers.Default) { registry.addAgentToGroup("group-1", "agent-$index") }
        }.awaitAll()

        val group = registry.getGroup("group-1")!!
        assertEquals("并发 10 次注册无丢失", 10, group.agentIds.size)
        assertEquals((1..10).map { "agent-$it" }.toSet(), group.agentIds.toSet())
        assertEquals(10, registry.groupsFlow.value.single().agentIds.size)
    }

    @Test
    fun addAgentToGroup_duplicateRegistration_returnsFalse() = runBlocking {
        val registry = newRegistry()
        registry.createGroup("group-2", "Group", emptyList())

        assertTrue(registry.addAgentToGroup("group-2", "agent-x"))
        assertTrue(!registry.addAgentToGroup("group-2", "agent-x"))
        assertEquals(listOf("agent-x"), registry.getGroup("group-2")!!.agentIds)
    }

    @Test
    fun acquire_sameSessionConcurrent_onlyOneGranted() {
        val arbitrator = ParallelArbitrator()
        val pool = Executors.newFixedThreadPool(10)
        val barrier = CyclicBarrier(10)
        try {
            val results = (1..10).map { index ->
                pool.submit<AcquireResult> {
                    barrier.await()
                    arbitrator.acquire("agent-$index", "group", "session-1", TriggerPriority.AI_SILENT)
                }
            }.map { it.get() }

            assertEquals(1, results.count { it is AcquireResult.Granted })
            assertEquals(9, results.count { it is AcquireResult.Denied })
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun acquire_distinctSessionsConcurrent_allGranted() {
        val arbitrator = ParallelArbitrator()
        val pool = Executors.newFixedThreadPool(10)
        val barrier = CyclicBarrier(10)
        try {
            val tickets = (1..10).map { index ->
                pool.submit<AcquireResult> {
                    barrier.await()
                    arbitrator.acquire("agent-$index", "group", "session-$index", TriggerPriority.AI_SILENT)
                }
            }.map { it.get() }

            assertTrue(tickets.all { it is AcquireResult.Granted })
            tickets.forEach { result ->
                val ticket = (result as AcquireResult.Granted).ticket
                arbitrator.release(ticket.ticketId)
            }
            assertTrue(
                arbitrator.acquire("agent-new", "group", "session-1", TriggerPriority.AI_SILENT)
                    is AcquireResult.Granted
            )
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun acquire_preemptedTicketIsRegisteredAndReleasable() {
        val arbitrator = ParallelArbitrator()
        val low = arbitrator.acquire("agent-low", "group", "session-1", TriggerPriority.AI_SILENT)
        assertTrue(low is AcquireResult.Granted)

        val high = arbitrator.acquire("agent-high", "group", "session-1", TriggerPriority.USER_DIRECT)
        assertTrue(high is AcquireResult.Granted)

        // 抢占后的票据必须已登记，release 能真正释放该 session 锁
        arbitrator.release((high as AcquireResult.Granted).ticket.ticketId)
        assertTrue(
            arbitrator.acquire("agent-next", "group", "session-1", TriggerPriority.AI_SILENT)
                is AcquireResult.Granted
        )
    }
}
