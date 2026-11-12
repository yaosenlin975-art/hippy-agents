package com.lin.hippyagent.core.tools.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

/**
 * M15 验收：响应体限长读取。
 * 读数口径：从流实际取走的字节数（consumed）即内存占用上界的直接观测。
 */
class WebFetchLimitTest {

    /** 可计数的有限流：共 totalBytes 个 'x'，记录实际被读取与关闭情况 */
    private class CountingFiniteStream(val totalBytes: Int) : InputStream() {
        var consumed = 0
        var closed = false

        override fun read(): Int =
            if (consumed >= totalBytes) -1 else {
                consumed++
                'x'.code
            }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (consumed >= totalBytes) return -1
            val n = minOf(len, totalBytes - consumed)
            for (i in 0 until n) b[off + i] = 'x'.code.toByte()
            consumed += n
            return n
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun `大响应限长读取不超过 2MB 且不全量读`() {
        val total = 10 * 1024 * 1024
        val stream = CountingFiniteStream(total)

        val start = System.nanoTime()
        val result = WebFetchTool.readBodyCapped(stream, Charsets.UTF_8)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000

        assertNull("10MB 响应应判定超限返回 null", result)
        assertTrue(
            "实际读取 ${stream.consumed} 字节应 ≤ 2MB+1（截断探测字节）",
            stream.consumed <= WebFetchTool.MAX_BODY_BYTES + 1
        )
        assertTrue(
            "实际读取 ${stream.consumed} 字节应远小于总量 $total（未全量读）",
            stream.consumed < total
        )
        assertTrue("流必须被关闭", stream.closed)
        println("WebFetchLimitTest: total=${total}B consumed=${stream.consumed}B capped=true elapsed=${elapsedMs}ms")
    }

    @Test
    fun `恰好 2MB 的响应完整返回`() {
        val stream = CountingFiniteStream(WebFetchTool.MAX_BODY_BYTES)

        val result = WebFetchTool.readBodyCapped(stream, Charsets.UTF_8)

        assertEquals("边界值应完整读回", WebFetchTool.MAX_BODY_BYTES, result!!.toByteArray().size)
        assertEquals(WebFetchTool.MAX_BODY_BYTES, stream.consumed)
        assertTrue(stream.closed)
    }

    @Test
    fun `超过 2MB 一个字节即判定超限`() {
        val stream = CountingFiniteStream(WebFetchTool.MAX_BODY_BYTES + 1)

        val result = WebFetchTool.readBodyCapped(stream, Charsets.UTF_8)

        assertNull(result)
        assertEquals("最多取走 2MB+1（探测字节）", WebFetchTool.MAX_BODY_BYTES + 1, stream.consumed)
        assertTrue(stream.closed)
    }

    @Test
    fun `小响应完整读取且关闭`() {
        val stream = CountingFiniteStream(1024)

        val result = WebFetchTool.readBodyCapped(stream, Charsets.UTF_8)

        assertEquals(1024, result!!.length)
        assertEquals(1024, stream.consumed)
        assertTrue(stream.closed)
    }
}
