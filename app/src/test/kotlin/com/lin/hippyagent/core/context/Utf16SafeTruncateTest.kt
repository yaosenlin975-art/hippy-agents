package com.lin.hippyagent.core.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * head+tail 截断的 UTF-16 安全边界（路线图 #10）。
 *
 * maxBytes=3000 时 headBudget=2100、tailBudget=880；
 * 用例让截断点正好落在真实代理对（😀 = U+1F600 = \uD83D\uDE00）中间，
 * 断言输出不含孤立代理项，且丢弃的是整个代理对而不是半个。
 *
 * 注：maxBytes 约束的是被保留的正文（head+tail ≤ headBudget+tailBudget），
 * 省略标记本身不计入预算——这是改动前既有口径，本卡不改截断比例。
 */
class Utf16SafeTruncateTest {

    private val manager = ContextManager()

    private val emoji = "😀"

    /** 省略标记的额外开销上界 */
    private val markupOverhead = 32

    @Test
    fun `头部截断点落在代理对中间时回退一位`() {
        // 索引 2099/2100 是 😀 的 high/low surrogate，take(2100) 原本会留下孤立 high surrogate
        val content = "a".repeat(2099) + emoji + "b".repeat(3000)
        assertEquals(5101, content.length)

        val output = manager.headAndTailTruncate(content, 3000)

        val expected = "a".repeat(2099) + "\n\n...[中间 2121 字符已省略]\n\n" + "b".repeat(880)
        assertEquals("应整对丢弃头部边界上的 emoji", expected, output)
        assertFalse(hasLoneSurrogate(output))
        assertTrue(output.length <= 3000 + markupOverhead)
    }

    @Test
    fun `尾部截断点落在代理对中间时前进一位`() {
        // 尾部切片起点 4001 正好是 😀 的 low surrogate，takeLast 原本会留下孤立 low surrogate
        val content = "x".repeat(4000) + emoji + "y".repeat(879)
        assertEquals(4881, content.length)

        val output = manager.headAndTailTruncate(content, 3000)

        val expected = "x".repeat(2100) + "\n\n...[中间 1901 字符已省略]\n\n" + "y".repeat(879)
        assertEquals("应整对丢弃尾部边界上的 emoji", expected, output)
        assertFalse(hasLoneSurrogate(output))
        assertTrue(output.length <= 3000 + markupOverhead)
    }

    @Test
    fun `纯 emoji 串截断后保持完整码点`() {
        val content = emoji.repeat(4000)
        assertEquals(8000, content.length)

        val output = manager.headAndTailTruncate(content, 3000)

        val expected = emoji.repeat(1050) + "\n\n...[中间 5020 字符已省略]\n\n" + emoji.repeat(440)
        assertEquals(expected, output)
        assertFalse(hasLoneSurrogate(output))
        assertTrue(output.length <= 3000 + markupOverhead)
    }

    @Test
    fun `中英 emoji 混合串截断不产生乱码`() {
        val content = "中文abc$emoji".repeat(600)
        assertEquals(4200, content.length)

        val output = manager.headAndTailTruncate(content, 3000)

        assertFalse(hasLoneSurrogate(output))
        assertTrue(output.length <= 3000 + markupOverhead)
        assertTrue("头部应完整包含中文", output.startsWith("中文abc$emoji"))
    }

    @Test
    fun `未超上限时原样返回`() {
        val content = "短内容$emoji"
        assertEquals(content, manager.headAndTailTruncate(content, 3000))
    }

    private fun hasLoneSurrogate(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                Character.isHighSurrogate(c) -> {
                    if (i + 1 >= text.length || !Character.isLowSurrogate(text[i + 1])) return true
                    i += 2
                }
                Character.isLowSurrogate(c) -> return true
                else -> i++
            }
        }
        return false
    }
}
