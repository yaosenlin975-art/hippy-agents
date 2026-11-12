package com.lin.hippyagent.ui.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 名字双写（agent.json + PROFILE.md）中 PROFILE.md 侧的纯函数回归。
 *
 * 真实模板格式：`assets/templates/PROFILE.md` 第 18 行为 `- **名字：**`（全角冒号在粗体内）。
 * 历史实现用同一正则，但写入仍在每次按键时并发读改写，后一次会用旧内容覆盖前一次。
 */
class ApplyNameToProfileMdTest {

    @Test
    fun `模板格式下只替换名字，保留其它内容`() {
        val content = "- **名字：** 旧名字\n- **角色**：助手\n\n正文"
        val updated = applyNameToProfileMd(content, "新名字")

        assertTrue(updated.contains("- **名字：** 新名字"))
        assertFalse(updated.contains("旧名字"))
        assertTrue(updated.contains("- **角色**：助手"))
        assertTrue(updated.contains("正文"))
    }

    @Test
    fun `半角冒号写在粗体外的历史写法同样命中`() {
        val updated = applyNameToProfileMd("- **名字**: 旧名\n正文", "新名")

        assertTrue(updated.contains("- **名字**: 新名"))
        assertFalse(updated.contains("旧名"))
    }

    @Test
    fun `没有名字行时按模板格式插入到首行`() {
        val updated = applyNameToProfileMd("# 档案\n正文", "小助手")

        assertTrue(updated.startsWith("- **名字：** 小助手\n"))
        assertTrue(updated.contains("# 档案"))
    }

    @Test
    fun `空内容时只产生名字行`() {
        assertEquals("- **名字：** 小助手\n", applyNameToProfileMd("", "小助手"))
    }

    @Test
    fun `名字含正则替换特殊字符时原样写入`() {
        val name = "A$1\\B"
        val updated = applyNameToProfileMd("- **名字：** 旧\n正文", name)

        assertTrue(updated.contains("- **名字：** $name"))
    }

    @Test
    fun `名字含换行时压平，不破坏 Markdown 结构`() {
        val updated = applyNameToProfileMd("- **名字：** 旧\n正文", "第一行\n第二行")

        assertTrue(updated.contains("- **名字：** 第一行 第二行"))
        assertTrue(updated.contains("正文"))
    }

    @Test
    fun `同一名字写入两次结果稳定`() {
        val once = applyNameToProfileMd("- **名字：** 旧\n正文", "小助手")
        val twice = applyNameToProfileMd(once, "小助手")

        assertEquals(once, twice)
    }
}
