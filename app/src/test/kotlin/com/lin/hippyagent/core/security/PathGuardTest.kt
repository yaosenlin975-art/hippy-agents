package com.lin.hippyagent.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PathGuardTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `normal relative path resolves under root`() {
        val root = tmp.newFolder("root")
        val resolved = PathGuard.resolveWithin(root, "notes/a.txt")
        assertEquals(File(root, "notes/a.txt").canonicalPath, resolved?.path)
    }

    @Test
    fun `blank path resolves to root`() {
        val root = tmp.newFolder("root")
        assertEquals(root.canonicalPath, PathGuard.resolveWithin(root, "")?.path)
    }

    @Test
    fun `parent traversal is rejected`() {
        val root = tmp.newFolder("root")
        assertNull(PathGuard.resolveWithin(root, "../escape.txt"))
        assertNull(PathGuard.resolveWithin(root, "a/../../escape.txt"))
    }

    @Test
    fun `absolute path is rejected`() {
        val root = tmp.newFolder("root")
        val outside = File(tmp.root, "outside.txt")
        assertNull(PathGuard.resolveWithin(root, outside.absolutePath))
    }

    @Test
    fun `symlink directory pointing outside root is rejected`() {
        val root = tmp.newFolder("root")
        val outside = tmp.newFolder("outside")
        File(outside, "secret.txt").writeText("secret")
        val link = File(root, "link")
        try {
            Files.createSymbolicLink(link.toPath(), outside.toPath())
        } catch (e: Exception) {
            assumeTrue("platform does not allow creating symlinks: ${e.message}", false)
            return
        }
        assertNull(PathGuard.resolveWithin(root, "link/secret.txt"))
    }
}
