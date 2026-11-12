package com.lin.hippyagent.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 离线模型能力目录（移植 opencode models-dev 分层探测）：目录命中 → 名称规则兜底。
 */
class ModelCapabilityCatalogTest {

    private val catalog = ModelCapabilityCatalog.fromJson(
        """
        {
          "version": 1,
          "models": [
            { "pattern": "*gpt*", "vision": false, "tools": true, "context_window": 8192 },
            { "pattern": "gpt-4o*", "vision": true, "tools": true, "context_window": 128000 },
            { "pattern": "*qwen3*", "vision": false, "tools": true, "reasoning": true, "context_window": 131072 },
            { "pattern": "*embed*", "vision": false, "tools": false }
          ]
        }
        """.trimIndent()
    )

    @Test
    fun `lookup picks most specific wildcard entry`() {
        val entry = catalog.lookup("gpt-4o-mini")
        assertEquals("gpt-4o*", entry?.pattern)
        assertTrue(entry!!.vision)
        assertEquals(128000, entry.contextWindow)
        assertEquals("name", entry.source)
    }

    @Test
    fun `lookup falls back to broader pattern`() {
        val entry = catalog.lookup("gpt-3.5-turbo")
        assertEquals("*gpt*", entry?.pattern)
        assertFalse(entry!!.vision)
    }

    @Test
    fun `unknown model has no catalog entry`() {
        assertNull(catalog.lookup("llama-3-8b"))
        assertNull(catalog.lookup(""))
    }

    @Test
    fun `invalid catalog json degrades to empty`() {
        val broken = ModelCapabilityCatalog.fromJson("{ not json")
        assertTrue(broken.entries().isEmpty())
        assertNull(broken.lookup("gpt-4o"))
    }

    @Test
    fun `detect prefers catalog and marks source`() {
        val detector = CapabilityDetector(catalog)
        val capabilities = detector.detect("gpt-4o-mini")

        assertEquals(CapabilitySource.CATALOG, capabilities.source)
        assertTrue(capabilities.vision)
        assertTrue(capabilities.tools)
        assertEquals(128000, capabilities.contextWindow)
    }

    @Test
    fun `detect falls back to name heuristics`() {
        val detector = CapabilityDetector(catalog)

        val vl = detector.detect("qwen2.5-vl-7b")
        assertEquals(CapabilitySource.NAME, vl.source)
        assertTrue(vl.vision)

        val reasoning = detector.detect("deepseek-r1-distill-qwen")
        assertTrue(reasoning.reasoning)
        assertFalse(reasoning.vision)

        val embedding = detector.detect("nomic-embed-text")
        assertFalse(embedding.tools)

        val plain = detector.detect("llama-3-8b")
        assertFalse(plain.vision)
        assertTrue(plain.tools)
        assertNull(plain.contextWindow)
        assertEquals(CapabilitySource.NAME, plain.source)
    }
}
