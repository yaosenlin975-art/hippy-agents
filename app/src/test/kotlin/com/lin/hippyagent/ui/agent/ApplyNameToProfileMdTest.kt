package com.lin.hippyagent.ui.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 名字双写（agent.json + PROFILE.md）中 PROFILE.md 侧的纯函数回归。
 *
 * 历史缺陷：updateName 每次按键都起一个协程读改写 PROFILE.md，无串行化，
 * 后一次会用旧内容覆盖前一次；这里先保证单次写入本身正确、幂等、转义安全。
 */
class ApplyNameToProfileMdTest {

    @Test
    fun `已有名字行时只替换名字，保留其它内容`() {
        val content = "- **名字**: 旧名字\n- **角色**: 助手\n\n正文"
        val updated = applyNameToProfileMd(content, "新名字")
        assertTrue(updated.contains("- **名字**: 新名字"))
        assertTrue(updated.contains("- **角色**: 助手"))
        assertTrue(updated.contains("正文"))
        assertTrue(!updated.contains("旧名字"))
    }

    @Test
    fun `全角冒号写法同样命中`() {
        val updated = applyNameToProfileMd("- **名字**：旧名\n正文", "新名")
        assertTrue(updated.contains("- **名字**：新名"))
    }

    @Test
    fun `没有名字行时插入到首行`() {
        val updated = applyNameToProfileMd("# 档案\n正文", "小助手")
        assertTrue(updated.startsWith("- **名字**: 小助手\n"))
        assertTrue(updated.contains("# 档案"))
    }

    @Test
    fun `空内容时只产生名字行`() {
        assertEquals("- **名字**: 小助手\n", applyNameToProfileMd("", "小助手"))
    }

    @Test
    fun `名字含正则替换特殊字符时原样写入`() {
        val name = "A$1\\B"
        val updated = applyNameToProfileMd("- **名字**: 旧\n正文", name)
        assertTrue(updated.contains("- **名字**: $name"))
    }

    @Test
    fun `名字含换行时压平，不破坏 Markdown 结构`() {
        val updated = applyNameToProfileMd("- **名字**: 旧\n正文", "第一行\n第二行")
        assertTrue(updated.contains("- **名字**: 第一行 第二行"))
        assertTrue(updated.contains("正文"))
    }

    @Test
    fun `同一名字写入两次结果稳定`() {
        val once = applyNameToProfileMd("- **名字**: 旧\n正文", "小助手")
        val twice = applyNameToProfileMd(once, "小助手")
        assertEquals(once, twice)
    }
}