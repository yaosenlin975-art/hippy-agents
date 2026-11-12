package com.lin.hippyagent.core.skill.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SkillSearchRootsTest {

    private fun normalized(path: File): String = path.path.replace('\\', '/')

    @Test
    fun `search roots include agents skills dir used by lobehub and skills cli`() {
        val roots = skillSearchRoots(File("/rootfs")).map { normalized(it) }

        assertTrue(
            "LobeHub / Skills.sh 的 -g 安装目录必须在复制来源里，实际：$roots",
            roots.any { it.endsWith("root/.agents/skills") }
        )
    }

    @Test
    fun `search roots keep legacy clawhub lobehub and plain skills dirs`() {
        val roots = skillSearchRoots(File("/rootfs")).map { normalized(it) }

        assertTrue(roots.any { it.endsWith("root/.clawhub/skills") })
        assertTrue(roots.any { it.endsWith("root/.lobehub/skills") })
        assertTrue(roots.any { it.endsWith("root/.skills") })
        assertTrue(roots.any { it.endsWith("root/skills") })
    }

    @Test
    fun `agents skills dir is searched before legacy plain dirs`() {
        val roots = skillSearchRoots(File("/rootfs")).map { normalized(it) }

        val agentsIndex = roots.indexOfFirst { it.endsWith("root/.agents/skills") }
        val plainIndex = roots.indexOfFirst { it.endsWith("root/skills") }
        assertTrue("agents 目录应优先命中，避免误取旧目录", agentsIndex in 0 until plainIndex)
    }

    @Test
    fun `search roots are anchored under given rootfs`() {
        val roots = skillSearchRoots(File("/tmp/proroot"))
        assertEquals(5, roots.size)
        roots.forEach { assertTrue(it.parentFile.path.replace('\\', '/').startsWith("/tmp/proroot")) }
    }
}
