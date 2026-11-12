package com.lin.hippyagent.core.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 回归测试（卡 196cdbe1）：调试信息采集的日志读取限定在文件尾部。
 * 旧实现 file.readLines() 会把整份日志载入内存并阻塞主线程。
 */
class DebugInfoTailReadTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `readTailLines 只读尾部且不超过上限`() {
        val file = tmp.newFile("big.log")
        val head = "ERROR HEAD-SHOULD-BE-SKIPPED\n"
        file.appendText(head)
        repeat(2000) { file.appendText("filler line $it 0123456789\n") }
        file.appendText("ERROR TAIL-LINE\n")

        val lines = readTailLines(file, maxBytes = 8 * 1024)

        assertTrue("尾部行应被读到", lines.any { it.contains("TAIL-LINE") })
        assertFalse("头部超出行应被丢弃", lines.any { it.contains("HEAD-SHOULD-BE-SKIPPED") })
        // 8KB 尾部大约百余行，远小于全文件 2000+ 行
        assertTrue("读取行数应受尾部字节数限制，实际 ${lines.size}", lines.size < 300)
    }

    @Test
    fun `readRecentErrors 只返回尾部错误行且不超过 10 条`() {
        val logDir = tmp.newFolder("logs")
        val file = File(logDir, "app.log")
        file.writeText("ERROR OLD\n")
        repeat(3000) { file.appendText("INFO filler $it\n") }
        repeat(12) { file.appendText("ERROR tail-$it\n") }

        val errors = readRecentErrors(logDir, maxTailBytes = 16 * 1024)

        assertEquals("最多返回 10 条", 10, errors.size)
        assertTrue("应取最新的尾部错误", errors.last().contains("tail-11"))
        assertFalse("头部旧错误不应出现", errors.any { it.contains("OLD") })
    }

    @Test
    fun `小文件按整份读取`() {
        val file = tmp.newFile("small.log")
        file.writeText("ERROR only-line\n")

        val lines = readTailLines(file, maxBytes = 1024)

        assertEquals(listOf("ERROR only-line"), lines)
    }
}
