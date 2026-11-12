package com.lin.hippyagent.core.model.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingMarkersTest {

    @Test
    fun `纯升级标记被识别且无原因文本`() {
        val result = NeedsProDetector.detect("我需要升级 <<<NEEDS_PRO>>>")
        assertTrue(result.hasMarker)
        val requested = result as NeedsProResult.REQUESTED
        assertNull(requested.reasonText)
    }

    @Test
    fun `带原因的标记单独出现时也能识别并带回原因`() {
        val result = NeedsProDetector.detect("<<<NEEDS_PRO: 跨文件重构>>>")
        assertTrue(result.hasMarker)
        val requested = result as NeedsProResult.REQUESTED
        assertEquals("跨文件重构", requested.reasonText)
    }

    @Test
    fun `带原因标记缺少原因文本时仍置 hasMarker`() {
        val result = NeedsProDetector.detect("<<<NEEDS_PRO: >>>")
        assertTrue(result.hasMarker)
        assertNull((result as NeedsProResult.REQUESTED).reasonText)
    }

    @Test
    fun `纯标记与原因标记同时出现时带回原因文本`() {
        val result = NeedsProDetector.detect("<<<NEEDS_PRO>>> 因为跨文件重构 <<<NEEDS_PRO: 跨文件重构>>>")
        val requested = result as NeedsProResult.REQUESTED
        assertEquals("跨文件重构", requested.reasonText)
    }

    @Test
    fun `stripMarker 同时剥离两种标记`() {
        val stripped = NeedsProDetector.stripMarker("<<<NEEDS_PRO>>>你好 <<<NEEDS_PRO: 原因>>>世界")
        assertEquals("你好 世界", stripped)
    }

    @Test
    fun `普通文本不含升级标记`() {
        assertEquals(NeedsProResult.NONE, NeedsProDetector.detect("帮我看下这段代码"))
    }

    @Test
    fun `模式切换声明大小写不敏感`() {
        assertEquals("work", SwitchDeclarationDetector.detectModeSwitch("<SWITCH_TO_MODE>Work</SWITCH_TO_MODE>"))
        assertNull(SwitchDeclarationDetector.detectModeSwitch("没有声明"))
    }

    @Test
    fun `模型切换声明解析与缺失`() {
        assertEquals("complex", SwitchDeclarationDetector.detectModelSwitch("<switch_to_model>complex</switch_to_model>"))
        assertNull(SwitchDeclarationDetector.detectModelSwitch("没有声明"))
    }

    @Test
    fun `stripAll 移除两类声明并去首尾空白`() {
        val stripped = SwitchDeclarationDetector.stripAll(
            "  <switch_to_mode>chat</switch_to_mode>保留 <switch_to_model>main</switch_to_model>  "
        )
        assertEquals("保留", stripped)
    }

    @Test
    fun `轻量模型契约包含升级标记说明`() {
        val contract = EscalationContract.getContract(isHeavyModel = false)
        assertTrue(contract.contains("<<<NEEDS_PRO>>>"))
        assertTrue(contract.contains("<<<NEEDS_PRO: 一句话原因>>>"))
    }

    @Test
    fun `重型模型契约声明标记无效`() {
        val contract = EscalationContract.getContract(isHeavyModel = true)
        assertTrue(contract.contains("升级标记对你无效"))
        assertFalse(contract.contains("<<<NEEDS_PRO>>>"))
    }
}
