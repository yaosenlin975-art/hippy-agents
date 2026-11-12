package com.lin.hippyagent.core.storage

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 工作区文件读/写/删/查三段路径都必须限制在 Agent 工作区内，`../` 与绝对路径一律拒绝。
 */
class WorkspaceManagerPathTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val agentId = "agentA"

    private fun setup(): Triple<WorkspaceManager, File, File> {
        val base = tmp.newFolder("base")
        val storage = mockk<StorageManager>()
        every { storage.getWorkingDir() } returns base
        val manager = WorkspaceManager(mockk<Context>(), storage)
        val agentDir = File(base, "workspaces/$agentId")
        return Triple(manager, base, agentDir)
    }

    @Test
    fun `normal relative path works for write read exists delete`() {
        val (manager, _, agentDir) = setup()

        assertTrue(manager.writeFile(agentId, "notes/a.txt", "hello"))
        assertEquals("hello", File(agentDir, "notes/a.txt").readText())
        assertEquals("hello", manager.readFile(agentId, "notes/a.txt"))
        assertTrue(manager.fileExists(agentId, "notes/a.txt"))
        assertEquals(1, manager.listFiles(agentId, "notes").size)
        assertTrue(manager.deleteFile(agentId, "notes/a.txt"))
        assertFalse(File(agentDir, "notes/a.txt").exists())
    }

    @Test
    fun `write rejects parent traversal`() {
        val (manager, base, _) = setup()

        assertFalse(manager.writeFile(agentId, "../../escape.txt", "pwn"))
        assertFalse(File(base, "escape.txt").exists())
    }

    @Test
    fun `read and exists reject parent traversal`() {
        val (manager, base, _) = setup()
        File(base, "secret.txt").writeText("secret")

        assertNull(manager.readFile(agentId, "../../secret.txt"))
        assertFalse(manager.fileExists(agentId, "../../secret.txt"))
    }

    @Test
    fun `delete rejects parent traversal and keeps victim`() {
        val (manager, base, _) = setup()
        val victim = File(base, "victim.txt").apply { writeText("keep") }

        assertFalse(manager.deleteFile(agentId, "../../victim.txt"))
        assertTrue(victim.exists())
    }

    @Test
    fun `listFiles rejects parent traversal`() {
        val (manager, _, _) = setup()

        assertTrue(manager.listFiles(agentId, "../..").isEmpty())
    }

    @Test
    fun `absolute path is rejected`() {
        val (manager, _, _) = setup()
        val outside = File(tmp.root, "abs.txt")

        assertFalse(manager.writeFile(agentId, outside.absolutePath, "pwn"))
        assertFalse(outside.exists())
    }
}
