package com.lin.hippyagent.core.tools

import com.lin.hippyagent.core.model.ModelToolDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M16 验收：LLM 传入 query 的 ReDoS 守卫与有界缓存。
 * 读数口径：search 实测耗时（ms）、缓存条目数。
 */
class RegexGuardTest {

    private fun registryWithEntries(): DeferredToolRegistry = DeferredToolRegistry().apply {
        register(ModelToolDefinition("web_fetch", "访问URL获取网页内容 " + "a".repeat(30) + " 抓取", emptyMap()))
        register(ModelToolDefinition("file_read", "读取本地文件内容", emptyMap()))
    }

    @Test
    fun `嵌套加号量词 200ms 内返回空结果`() {
        val registry = registryWithEntries()
        val query = "(a+)+\$"

        val start = System.nanoTime()
        val result = registry.search(query)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000

        assertTrue("嵌套量词模式应返回空结果，实际 ${result.size} 条", result.isEmpty())
        assertTrue("实测 ${elapsedMs}ms 应 < 200ms", elapsedMs < 200)
        println("RegexGuardTest: query='$query' elapsed=${elapsedMs}ms results=0")
    }

    @Test
    fun `嵌套星号量词同样拒绝`() {
        val registry = registryWithEntries()

        val start = System.nanoTime()
        val result = registry.search("(.*)*x")
        val elapsedMs = (System.nanoTime() - start) / 1_000_000

        assertTrue(result.isEmpty())
        assertTrue("实测 ${elapsedMs}ms 应 < 200ms", elapsedMs < 200)
        println("RegexGuardTest: query='(.*)*x' elapsed=${elapsedMs}ms results=0")
    }

    @Test
    fun `超长模式拒绝并返回空结果`() {
        val registry = registryWithEntries()
        val longPattern = "a".repeat(DeferredToolRegistry.MAX_PATTERN_LENGTH + 1)

        val result = registry.search(longPattern)

        assertTrue(result.isEmpty())
    }

    @Test
    fun `正常模式仍可命中`() {
        val registry = registryWithEntries()

        val result = registry.search("web")

        assertTrue("正常模式应命中", result.isNotEmpty())
        assertEquals("web_fetch", result.first().name)
    }

    @Test
    fun `非法正则回退字面量不抛异常`() {
        val registry = registryWithEntries()

        val result = registry.search("[")

        assertTrue("非法正则应回退字面量并返回空结果", result.isEmpty())
    }

    @Test
    fun `缓存有界不超过 64`() {
        val registry = registryWithEntries()

        repeat(100) { i -> registry.search("prefix${i}suffix") }

        assertTrue(
            "缓存 ${registry.cacheSize()} 应 ≤ ${DeferredToolRegistry.MAX_CACHE_ENTRIES}",
            registry.cacheSize() <= DeferredToolRegistry.MAX_CACHE_ENTRIES
        )
        println("RegexGuardTest: 100 个不同模式后 cacheSize=${registry.cacheSize()} (上限 ${DeferredToolRegistry.MAX_CACHE_ENTRIES})")
    }
}
