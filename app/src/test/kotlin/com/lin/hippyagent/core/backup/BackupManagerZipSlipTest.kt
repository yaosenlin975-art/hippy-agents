package com.lin.hippyagent.core.backup

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 备份恢复解压必须阻止 Zip Slip：entry 名带 ../ 时不得写出临时目录之外。
 */
class BackupManagerZipSlipTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `restore skips escaping entry but keeps normal entry`() = runBlocking {
        val filesDir = tmp.newFolder("files")
        val cacheDir = tmp.newFolder("cache")
        val context = mockk<Context>()
        every { context.filesDir } returns filesDir
        every { context.cacheDir } returns cacheDir

        val backups = File(filesDir, "backups").apply { mkdirs() }
        ZipOutputStream(FileOutputStream(File(backups, "evil.zip"))).use { zos ->
            zos.putNextEntry(ZipEntry("../escape.txt"))
            zos.write("pwn".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("workspace/ok.txt"))
            zos.write("ok".toByteArray())
            zos.closeEntry()
        }

        val result = BackupManager(context).restoreBackup("evil")

        assertTrue(result.isSuccess)
        assertFalse(File(cacheDir, "escape.txt").exists())
        assertEquals("ok", File(filesDir, "workspace/ok.txt").readText())
    }
}
