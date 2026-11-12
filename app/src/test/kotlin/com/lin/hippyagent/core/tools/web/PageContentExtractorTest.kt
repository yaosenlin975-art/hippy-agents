package com.lin.hippyagent.core.tools.web

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PageContentExtractor 的离线测试：WebViewController 用 mock 替换，
 * JS 返回值用本地 HTML 夹具对应的文本/JSON，不启动 WebView、不发网络请求。
 */
class PageContentExtractorTest {

    private fun extractor(
        structured: String? = null,
        visibleText: String? = null,
        interactable: String? = null,
        title: String? = null
    ): PageContentExtractor {
        val controller = mockk<WebViewController>(relaxed = true)
        coEvery { controller.evaluateJs(BrowserActionScripts.GET_STRUCTURED_CONTENT) } returns structured
        coEvery { controller.evaluateJs(BrowserActionScripts.GET_VISIBLE_TEXT) } returns visibleText
        coEvery { controller.evaluateJs(BrowserActionScripts.GET_INTERACTABLE_ELEMENTS) } returns interactable
        coEvery { controller.evaluateJs(BrowserActionScripts.GET_TITLE) } returns title
        return PageContentExtractor(controller)
    }

    @Test
    fun `普通文章页解析出标题描述标题列表与链接`() = runTest {
        val json = """
            {"title":"Rust 入门","description":"一篇入门文章",
             "headings":["H1: Rust 入门","H2: 安装"],
             "links":["Rust 官网 -> https://www.rust-lang.org"]}
        """.trimIndent()

        val structured = extractor(structured = json).extractStructured()

        assertEquals("Rust 入门", structured.title)
        assertEquals("一篇入门文章", structured.description)
        assertEquals(listOf("H1: Rust 入门", "H2: 安装"), structured.headings)
        assertEquals(listOf("Rust 官网 -> https://www.rust-lang.org"), structured.links)
    }

    @Test
    fun `空页返回空结构化内容`() = runTest {
        val structured = extractor(structured = null).extractStructured()
        assertEquals("", structured.title)
        assertEquals("", structured.description)
        assertTrue(structured.headings.isEmpty())
        assertTrue(structured.links.isEmpty())

        val text = extractor(visibleText = null).extractVisibleText()
        assertEquals("", text)
    }

    @Test
    fun `结构化 JSON 缺字段时回落为空值`() = runTest {
        val structured = extractor(structured = """{"title":"只有标题"}""").extractStructured()
        assertEquals("只有标题", structured.title)
        assertEquals("", structured.description)
        assertTrue(structured.headings.isEmpty())
    }

    @Test
    fun `结构化 JSON 非法时降级为空结构而不是抛异常`() = runTest {
        val structured = extractor(structured = "<html>不是 JSON</html>").extractStructured()
        assertEquals("", structured.title)
        assertEquals("", structured.description)
    }

    @Test
    fun `脚本样式噪音页的可见文本原样透传`() = runTest {
        // GET_VISIBLE_TEXT 已在 WebView 侧剔除 script/style/svg，提取器只做透传
        val cleaned = "第一段正文\n第二段正文"
        val summary = extractor(visibleText = cleaned).formatPageSummary()

        assertTrue(summary.contains("第一段正文"))
        assertTrue(summary.contains("第二段正文"))
        assertFalse(summary.contains("script"))
        assertTrue(summary.contains("## Page Text"))
    }

    @Test
    fun `超长页按 maxLength 截断并标注剩余字符数`() = runTest {
        val text = "字".repeat(5000)
        val summary = extractor(visibleText = text).formatPageSummary(maxLength = 3000)

        assertTrue(summary.contains("字".repeat(3000)))
        assertTrue(summary.contains("[... 2000 more chars]"))
        assertFalse(summary.contains("字".repeat(3001)))
    }

    @Test
    fun `乱码页中的替换字符原样保留`() = runTest {
        val garbled = "标题\uFFFD乱码\uFFFD内容"
        assertEquals(garbled, extractor(visibleText = garbled).extractVisibleText())
    }

    @Test
    fun `摘要包含标题描述标题列表与最多 10 条链接`() = runTest {
        val links = (1..15).map { "\"链接$it -> https://example.com/$it\"" }.joinToString(",")
        val json = """{"title":"T","description":"D","headings":["H1: A"],"links":[$links]}"""

        val summary = extractor(structured = json, visibleText = "正文").formatPageSummary()

        assertTrue(summary.contains("## Title: T"))
        assertTrue(summary.contains("## Description: D"))
        assertTrue(summary.contains("## Headings"))
        assertTrue(summary.contains("- H1: A"))
        assertTrue(summary.contains("## Links (15)"))
        assertTrue(summary.contains("链接10"))
        assertFalse(summary.contains("链接11"))
    }

    @Test
    fun `空结构摘要只有 Page Text 段`() = runTest {
        val summary = extractor(structured = """{"title":"","description":""}""", visibleText = "正文")
            .formatPageSummary()

        assertFalse(summary.contains("## Title"))
        assertFalse(summary.contains("## Headings"))
        assertTrue(summary.contains("## Page Text"))
        assertTrue(summary.contains("正文"))
    }

    @Test
    fun `可交互元素解析出索引标签与坐标`() = runTest {
        val json = """
            [{"index":0,"tag":"button","text":"提交","id":"submit","className":"btn primary",
              "rect":{"x":10,"y":20,"w":100,"h":30}},
             {"index":1,"tag":"a","text":"详情","id":"","className":"link"}]
        """.trimIndent()

        val elements = extractor(interactable = json).getInteractableElements()

        assertEquals(2, elements.size)
        assertEquals(0, elements[0].index)
        assertEquals("button", elements[0].tag)
        assertEquals("提交", elements[0].text)
        assertEquals("submit", elements[0].id)
        assertEquals("btn primary", elements[0].className)
        assertEquals(10f, elements[0].rect!!.x)
        assertEquals(30f, elements[0].rect!!.h)
        assertNull(elements[1].rect)
    }

    @Test
    fun `可交互元素 JSON 非法或缺失时返回空列表`() = runTest {
        assertTrue(extractor(interactable = "not-json").getInteractableElements().isEmpty())
        assertTrue(extractor(interactable = null).getInteractableElements().isEmpty())
    }

    @Test
    fun `页面标题为空时返回空串`() = runTest {
        assertEquals("", extractor(title = null).getTitle())
        assertEquals("首页", extractor(title = "首页").getTitle())
    }
}
