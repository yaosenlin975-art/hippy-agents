package com.lin.hippyagent.core.memory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MemoryStoreLazyLoadTest {

    private fun entryFile(dir: File, id: String): File =
        File(dir, "$id.json").apply {
            writeText("""{"id":"$id","content":"hello-$id","timestamp":1,"type":"LONG_TERM"}""")
        }

    @Test
    fun `构造时不读盘，首次访问才加载`() {
        val dir = Files.createTempDirectory("mem-lazy").toFile()
        entryFile(dir, "a")

        val store = LocalMemoryStore(dir)
        // 构造后到首次访问之间删掉文件：若构造时已读盘，这里仍能查到
        File(dir, "a.json").delete()

        val all = runBlocking { store.getAll().getOrThrow() }

        assertTrue("构造阶段不应读盘，实际加载到 ${all.size} 条", all.isEmpty())
        dir.deleteRecursively()
    }

    @Test
    fun `首次访问后磁盘条目全部可见`() {
        val dir = Files.createTempDirectory("mem-load").toFile()
        entryFile(dir, "a")
        entryFile(dir, "b")

        val store = LocalMemoryStore(dir)
        val all = runBlocking { store.getAll().getOrThrow() }

        assertEquals(setOf("a", "b"), all.map { it.id }.toSet())
        dir.deleteRecursively()
    }
}
