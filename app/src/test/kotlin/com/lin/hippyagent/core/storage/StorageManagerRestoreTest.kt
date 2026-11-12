package com.lin.hippyagent.core.storage

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 「从最近备份恢复」回归：备份源与恢复目标同在 filesDir 下，
 * 恢复必须先搬运备份源再清理目标，否则数据全灭。
 */
class StorageManagerRestoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun manager(filesDir: File, cacheDir: File): StorageManager {
        val context = mockk<Context>()
        every { context.filesDir } returns filesDir
        every { context.cacheDir } returns cacheDir
        return StorageManager(context)
    }

    @Test
    fun `restore rewrites filesDir from backup instead of wiping both`() {
        val filesDir = tmp.newFolder("files")
        val cacheDir = tmp.newFolder("cache")

        val backup = File(filesDir, "backup_1000").apply { mkdirs() }
        File(backup, "databases").mkdirs()
        File(backup, "databases/app.db").writeText("db-from-backup")
        File(backup, "shared_prefs").mkdirs()
        File(backup, "shared_prefs/ui.xml").writeText("<map/>")

        // 当前运行时残留，应被备份内容整体替换
        File(filesDir, "databases").mkdirs()
        File(filesDir, "databases/app.db").writeText("stale-db")
        File(filesDir, "stale.txt").writeText("old")

        val result = manager(filesDir, cacheDir).restoreFromLatestBackup()

        assertTrue(result.isSuccess)
        // 备份源内容确实被搬回目标（旧实现先删 filesDir 会把源一起删掉，这里只会得到空目录）
        assertEquals(2, result.getOrNull())
        assertEquals("db-from-backup", File(filesDir, "databases/app.db").readText())
        assertEquals("<map/>", File(filesDir, "shared_prefs/ui.xml").readText())
        assertFalse(File(filesDir, "stale.txt").exists())
        assertFalse(backup.exists())
        assertTrue(cacheDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun `restore fails cleanly when no backup exists`() {
        val filesDir = tmp.newFolder("files")
        val cacheDir = tmp.newFolder("cache")
        File(filesDir, "keep.txt").writeText("keep")

        val result = manager(filesDir, cacheDir).restoreFromLatestBackup()

        assertTrue(result.isFailure)
        assertEquals("keep", File(filesDir, "keep.txt").readText())
        assertTrue(cacheDir.listFiles().isNullOrEmpty())
    }
}
