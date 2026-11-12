package com.lin.hippyagent.core.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * M17 验收：records 并发安全 + persist 去抖。
 * 读数口径：并发 record 的异常情况、最终 apiCalls、persistCount 落盘次数。
 */
class TokenUsageConcurrencyTest {

    private fun newManager(): Pair<TokenUsageManager, java.io.File> {
        val dir = Files.createTempDirectory("token-usage-test").toFile()
        return TokenUsageManager(dir) to dir
    }

    @Test
    fun `20 协程并发 record 不抛异常且记录数等于 20`() = runBlocking {
        val (manager, _) = newManager()

        val start = System.nanoTime()
        (1..20).map { i ->
            async(Dispatchers.Default) {
                manager.recordUsage(
                    providerId = "provider-$i",
                    modelName = "model-$i",
                    inputTokens = 10 * i,
                    outputTokens = 5 * i,
                    agentId = "agent-$i"
                )
            }
        }.awaitAll()
        val elapsedMs = (System.nanoTime() - start) / 1_000_000

        val usage = manager.getUsage()
        assertEquals("并发 record 后记录数应 = 20", 20L, usage.apiCalls)
        assertEquals((1..20).sumOf { it * 10 }.toLong(), usage.inputTokens)
        assertEquals((1..20).sumOf { it * 15 }.toLong(), usage.totalTokens)
        println("TokenUsageConcurrencyTest: 20 并发 record elapsed=${elapsedMs}ms apiCalls=${usage.apiCalls}")
    }

    @Test
    fun `去抖生效 20 条记录合并为 1 次落盘而非 20 次`() = runBlocking {
        val (manager, dir) = newManager()

        repeat(20) { i -> manager.recordUsage("p", "m", 1, 1, "a-$i") }

        assertEquals(
            "去抖窗口（${TokenUsageManager.PERSIST_DEBOUNCE_MS}ms）内 20 条 record 不应立即落盘（旧实现为 20 次全量写）",
            0,
            manager.persistCount.get()
        )

        val deadline = System.currentTimeMillis() + 10_000
        while (manager.persistCount.get() < 1 && System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
        }
        assertEquals("去抖到期后应恰好合并为 1 次落盘", 1, manager.persistCount.get())

        val usageFile = java.io.File(dir, "token_usage.json")
        assertTrue("落盘文件应存在", usageFile.exists())

        val reloaded = TokenUsageManager(dir)
        assertEquals("落盘内容应含全部 20 条记录", 20L, reloaded.getUsage().apiCalls)
        println("TokenUsageConcurrencyTest: 20 records -> persistCount=${manager.persistCount.get()} (旧实现=20)")
    }

    @Test
    fun `并发读写不抛 ConcurrentModificationException`() = runBlocking {
        val (manager, _) = newManager()

        val writers = (1..10).map { i ->
            async(Dispatchers.Default) {
                repeat(5) { j -> manager.recordUsage("p", "m-$i-$j", 1, 1, "a") }
            }
        }
        val readers = (1..10).map {
            async(Dispatchers.Default) {
                repeat(20) {
                    manager.getUsage()
                    manager.getSummary(agentId = "a")
                    manager.getDailyTrends()
                }
            }
        }

        (writers + readers).awaitAll()

        assertEquals(50L, manager.getUsage().apiCalls)
    }
}
