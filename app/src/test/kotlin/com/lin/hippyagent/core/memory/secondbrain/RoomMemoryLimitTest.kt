package com.lin.hippyagent.core.memory.secondbrain

// 被测类实体包为 commonmemory（secondbrain 目录下的历史包名，勿按目录改 package）
import com.lin.hippyagent.core.memory.commonmemory.MemoryDao
import com.lin.hippyagent.core.memory.commonmemory.MemoryEntity
import com.lin.hippyagent.core.memory.commonmemory.RoomMemoryRepositoryImpl
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomMemoryLimitTest {

    private val dao = mockk<MemoryDao>(relaxed = true)

    private fun entity(id: String, updatedAt: Long) = MemoryEntity(
        id = id,
        userKey = "user:owner",
        type = "preference",
        summary = "s-$id",
        detail = null,
        scope = "active",
        evidenceKind = "direct",
        confidence = 1f,
        importance = 1f,
        durability = 1f,
        evidenceCount = 0,
        dismissed = false,
        createdAt = 0L,
        updatedAt = updatedAt,
        lastSeenAt = 0L,
        lastUsedAt = null
    )

    @Test
    fun `findActive 的 limit 下推到 SQL 而不是全量后 take`() = runBlocking {
        coEvery { dao.findActive(any(), any()) } returns emptyList()

        RoomMemoryRepositoryImpl(dao).findActive(7)

        coVerify(exactly = 1) { dao.findActive(7, 0) }
    }

    @Test
    fun `limit=150 时 DAO 收到 150 并原样返回 150 条`() = runBlocking {
        val rows = (0 until 150).map { entity(id = "m$it", updatedAt = it.toLong()) }
        coEvery { dao.findActive(150, 0) } returns rows

        val result = RoomMemoryRepositoryImpl(dao).findActive(150)

        assertEquals(150, result.size)
        coVerify(exactly = 1) { dao.findActive(150, 0) }
    }

    @Test
    fun `findActiveByAgentId 的 limit 与 agentId 一起下推`() = runBlocking {
        coEvery { dao.findActiveByAgentId(any(), any(), any()) } returns emptyList()

        RoomMemoryRepositoryImpl(dao).findActiveByAgentId("agent-1", 5)

        coVerify(exactly = 1) { dao.findActiveByAgentId("agent-1", 5, 0) }
    }

    @Test
    fun `findAll 的 limit 下推`() = runBlocking {
        coEvery { dao.findAll(any(), any()) } returns emptyList()

        RoomMemoryRepositoryImpl(dao).findAll(3)

        coVerify(exactly = 1) { dao.findAll(3, 0) }
    }

    @Test
    fun `FTS 为空回退路径同样受 limit 约束`() = runBlocking {
        coEvery { dao.findActiveByAgentId(any(), any(), any()) } returns emptyList()
        val repo = RoomMemoryRepositoryImpl(dao)

        val result = repo.searchFtsByAgentId("   ", "agent-1", 9)

        assertTrue(result.isEmpty())
        coVerify(exactly = 1) { dao.findActiveByAgentId("agent-1", 9, 0) }
    }
}
