package com.lin.hippyagent.core.tools.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebBrowserActionScriptsTest {

    private fun placeholders(script: String, token: String): Int =
        Regex(Regex.escape(token)).findAll(script).count()

    @Test
    fun `所有脚本已去除模板缩进且以 IIFE 收尾`() {
        val scripts = listOf(
            BrowserActionScripts.CLICK_BY_TEXT,
            BrowserActionScripts.CLICK_BY_SELECTOR,
            BrowserActionScripts.CLICK_BY_INDEX,
            BrowserActionScripts.TYPE_TEXT,
            BrowserActionScripts.GET_VISIBLE_TEXT,
            BrowserActionScripts.GET_HTML,
            BrowserActionScripts.SCROLL,
            BrowserActionScripts.ELEMENT_EXISTS,
            BrowserActionScripts.GET_INTERACTABLE_ELEMENTS,
            BrowserActionScripts.GET_STRUCTURED_CONTENT,
            BrowserActionScripts.GET_TITLE
        )
        scripts.forEach { script ->
            assertFalse("脚本首部残留缩进: $script", script.startsWith(" "))
            assertFalse("脚本首部残留换行: $script", script.startsWith("\n"))
            assertTrue("脚本未以右括号收尾: $script", script.trimEnd().endsWith(")"))
            assertTrue("脚本缺少 function: $script", script.startsWith("(function"))
        }
    }

    @Test
    fun `按文本点击只有文本占位符并返回结构化结果`() {
        val script = BrowserActionScripts.CLICK_BY_TEXT

        assertEquals(1, placeholders(script, "%s"))
        assertEquals(0, placeholders(script, "%d"))
        assertTrue(script.contains("querySelectorAll('a, button, span, div, [role=button]')"))
        assertTrue(script.contains("el.innerText.trim() === text"))
        assertTrue(script.contains("success: true"))
        assertTrue(script.contains("No element with text: "))
        // 命中文本截断到 100 字，避免回传整段 DOM 文本
        assertTrue(script.contains("slice(0, 100)"))
    }

    @Test
    fun `按选择器点击只有一个字符串占位符`() {
        val script = BrowserActionScripts.CLICK_BY_SELECTOR

        assertEquals(1, placeholders(script, "%s"))
        assertTrue(script.contains("document.querySelector(selector)"))
        assertTrue(script.contains("No element for selector: "))
    }

    @Test
    fun `按索引点击使用整数占位符并校验越界`() {
        val script = BrowserActionScripts.CLICK_BY_INDEX

        assertEquals(1, placeholders(script, "%d"))
        assertEquals(0, placeholders(script, "%s"))
        assertTrue(script.contains("index >= 0 && index < elements.length"))
        assertTrue(script.contains("Invalid index: "))
    }

    @Test
    fun `输入文本脚本按 selector 与 text 两个占位符顺序填充并派发事件`() {
        val script = BrowserActionScripts.TYPE_TEXT

        assertEquals(2, placeholders(script, "%s"))
        assertTrue(script.startsWith("(function(selector, text)"))
        assertTrue(script.contains("el.focus()"))
        assertTrue(script.contains("el.value = text"))
        assertTrue(script.contains("new Event('input', { bubbles: true })"))
        assertTrue(script.contains("new Event('change', { bubbles: true })"))
        // 调用点参数顺序：先 selector 再 text
        assertTrue(script.indexOf("('%s', '%s')") > script.indexOf("el.value = text"))
    }

    @Test
    fun `滚动脚本接受方向字符串与像素整数`() {
        val script = BrowserActionScripts.SCROLL

        assertEquals(1, placeholders(script, "%s"))
        assertEquals(1, placeholders(script, "%d"))
        assertTrue(script.contains("direction === 'down'"))
        assertTrue(script.contains("direction === 'up'"))
        assertTrue(script.contains("window.scrollBy(opts)"))
        assertTrue(script.contains("scrollY"))
    }

    @Test
    fun `元素存在性脚本同步返回且不依赖 Promise`() {
        val script = BrowserActionScripts.ELEMENT_EXISTS

        assertEquals(1, placeholders(script, "%s"))
        assertEquals(0, placeholders(script, "%d"))
        // evaluateJavascript 不等待 Promise，脚本必须是同步返回
        assertFalse("不应使用 Promise", script.contains("new Promise"))
        assertFalse("不应在页面内轮询", script.contains("setTimeout"))
        assertTrue(script.contains("document.querySelector(selector)"))
        assertTrue(script.contains("success: !!el"))
    }

    @Test
    fun `可见文本脚本剔除脚本样式与 svg`() {
        val script = BrowserActionScripts.GET_VISIBLE_TEXT

        assertEquals(0, placeholders(script, "%s"))
        assertTrue(script.contains("document.body.cloneNode(true)"))
        assertTrue(script.contains("'script, style, noscript, svg'"))
        assertTrue(script.contains("clone.innerText"))
    }

    @Test
    fun `页面 HTML 与标题脚本走 document 根节点`() {
        assertTrue(BrowserActionScripts.GET_HTML.contains("document.documentElement.outerHTML"))
        assertTrue(BrowserActionScripts.GET_TITLE.contains("document.title"))
    }

    @Test
    fun `可交互元素脚本限制 100 条并输出坐标`() {
        val script = BrowserActionScripts.GET_INTERACTABLE_ELEMENTS

        assertTrue(script.contains("slice(0, 100)"))
        assertTrue(script.contains("tagName.toLowerCase()"))
        assertTrue(script.contains("getBoundingClientRect()"))
        assertTrue(script.contains("className"))
        assertTrue(script.contains("Math.round"))
    }

    @Test
    fun `结构化内容脚本只收 http 链接且限制 20 条`() {
        val script = BrowserActionScripts.GET_STRUCTURED_CONTENT

        assertTrue(script.contains("meta[name=description]"))
        assertTrue(script.contains("'h1,h2,h3'"))
        assertTrue(script.contains("startsWith('http')"))
        assertTrue(script.contains("slice(0, 20)"))
        assertTrue(script.contains("JSON.stringify({ title: title, description: desc"))
    }

    @Test
    fun `页面交互结果数据结构默认值正确`() {
        val ok = ActionResult(success = true)
        assertEquals(null, ok.error)
        assertEquals(null, ok.text)

        val rect = ElementRect(x = 1f, y = 2f, w = 3f, h = 4f)
        val element = InteractableElement(index = 0, tag = "a", text = "t", id = "", className = "", rect = rect)
        assertEquals(4f, element.rect!!.h)

        val content = StructuredContent(title = "t", description = "d")
        assertTrue(content.headings.isEmpty())
        assertTrue(content.links.isEmpty())
    }
}
