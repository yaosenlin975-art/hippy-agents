package com.lin.hippyagent.core.model.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageBudgetPolicyTest {

    private fun image(i: Int) = BudgetImage(
        id = "img$i",
        attachmentPath = "/files/shots/shot$i.jpg",
        width = 2048,
        height = 1536
    )

    private fun history(count: Int, text: String = ""): List<BudgetMessage> =
        (0 until count).map { BudgetMessage(id = "m$it", role = "user", text = text, images = listOf(image(it))) }

    @Test
    fun `十张图只保留最新两张其余换占位符`() {
        val policy = ImageBudgetPolicy(budget = 100_000, keepLatest = 2, profile = VisionProfile.HIGH)
        val result = policy.apply(history(10))

        assertEquals("只保留最新 2 张", 2, result.keptImages)
        assertEquals("其余 8 条卸成占位符", 8, result.unloaded.size)
        assertEquals(
            "被剥离的是最旧的 8 张",
            (0 until 8).map { "img$it" }.toSet(),
            result.unloaded.map { it.imageId }.toSet()
        )
        assertEquals("占位符带可读附件路径", "[图片已卸载: /files/shots/shot0.jpg]", result.unloaded.first().placeholder)

        val keptMessages = result.messages.filter { it.images.isNotEmpty() }
        assertEquals(2, keptMessages.size)
        assertEquals(setOf("img8", "img9"), keptMessages.flatMap { it.images }.map { it.id }.toSet())

        // 旧图消息原文保留 + 占位符，图片列表清空
        val dropped = result.messages.first { it.id == "m0" }
        assertTrue(dropped.images.isEmpty())
        assertTrue(dropped.text.contains("[图片已卸载: /files/shots/shot0.jpg]"))

        // 预算共享：总量 = 文本 + 图片
        assertTrue(result.totalTokens == result.textTokens + 2 * VisionProfile.HIGH.tokensPerImage)
    }

    @Test
    fun `文本占用预算时先卸图而不是截文本`() {
        val longText = "x".repeat(4000) // UTF-8 4000 字节 / 4 = 1000 tokens
        val messages = listOf(BudgetMessage(id = "text", role = "user", text = longText)) + history(10)

        // 预算充足：文本 1000 + 2 图 * 765 = 2530，全部计入同一预算
        val roomy = ImageBudgetPolicy(budget = 100_000, keepLatest = 2, profile = VisionProfile.HIGH).apply(messages)
        assertEquals(1000, roomy.textTokens)
        assertEquals(2530, roomy.totalTokens)
        assertTrue(roomy.withinBudget)

        // 预算 2000：2530 超了，先卸掉最旧的一张保留图 → 1000 + 765 = 1765
        val tight = ImageBudgetPolicy(budget = 2000, keepLatest = 2, profile = VisionProfile.HIGH).apply(messages)
        assertTrue("卸图后必须回到预算内", tight.withinBudget)
        assertEquals("文本 token 不变（没有截文本）", 1000, tight.textTokens)
        assertEquals("只剩 1 张图", 1, tight.keptImages)
        assertEquals(1765, tight.totalTokens)
        assertEquals("卸图数量比单纯保留策略多一张", 9, tight.unloaded.size)
        assertEquals("文本没有额外缺口", 0, tight.textOverflowTokens)
        assertEquals("文本原文未被改动", longText, tight.messages.first().text)
        assertEquals("被卸掉的是次新的那张", "img8", tight.unloaded.first { it.imageId == "img8" }.imageId)
    }

    @Test
    fun `不支持图片的模型一张都不注入`() {
        val result = ImageBudgetPolicy(budget = 100_000, keepLatest = 2, profile = VisionProfile.NONE).apply(history(10))

        assertEquals(0, result.keptImages)
        assertEquals(10, result.unloaded.size)
        assertEquals(0, result.imageTokens)
        assertEquals(result.textTokens, result.totalTokens)
        assertTrue(result.messages.all { it.images.isEmpty() })
        assertTrue("每张图都留下占位符", result.messages.all { it.text.contains("[图片已卸载") })
    }

    @Test
    fun `按模型档缩放单图最长边`() {
        val high = ImageBudgetPolicy(budget = 100_000, keepLatest = 2, profile = VisionProfile.HIGH).apply(history(2))
        assertEquals(1024, high.scaledEdges["img1"])
        assertEquals(1024, high.scaledEdges["img0"])

        val standard = ImageBudgetPolicy(budget = 100_000, keepLatest = 2, profile = VisionProfile.STANDARD)
            .apply(history(2))
        assertEquals(768, standard.scaledEdges["img1"])
        assertEquals(2 * VisionProfile.STANDARD.tokensPerImage, standard.imageTokens)
    }

    @Test
    fun `模型族判定`() {
        assertEquals(VisionProfile.HIGH, VisionProfile.forModel("openai/gpt-4o-mini"))
        assertEquals(VisionProfile.STANDARD, VisionProfile.forModel("Qwen/Qwen2-VL-7B"))
        assertEquals(VisionProfile.NONE, VisionProfile.forModel("deepseek-chat"))
    }
}
