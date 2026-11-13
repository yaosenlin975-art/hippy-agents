package com.lin.hippyagent.core.hooks.system

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * M24：系统广播接收器导出面回归 —— 注册 flags 全部 NOT_EXPORTED，
 * 第三方 App 伪造系统广播不能触发 Agent 回合。
 */
class SystemHooksReceiverFlagsTest {

    private val sourceDir: File = listOf(
        File("src/main/kotlin/com/lin/hippyagent/core/hooks/system"),
        File("app/src/main/kotlin/com/lin/hippyagent/core/hooks/system")
    ).first { it.isDirectory }

    @Test
    fun `注册 flags 常量表全部为 NOT_EXPORTED`() {
        assertEquals("常量表应覆盖 6 个注册广播接收器的 hook", 6, SYSTEM_RECEIVER_FLAGS.size)
        SYSTEM_RECEIVER_FLAGS.forEach { (hookName, flag) ->
            assertEquals("hook $hookName 的注册 flags 应为 NOT_EXPORTED",
                Context.RECEIVER_NOT_EXPORTED, flag)
        }
    }

    @Test
    fun `SystemHooks 源码不再直接引用 RECEIVER_EXPORTED`() {
        val text = File(sourceDir, "SystemHooks.kt").readText()
        assertFalse("不应再出现 Context.RECEIVER_EXPORTED", text.contains("Context.RECEIVER_EXPORTED"))
        assertEquals(
            "6 处注册都应引用统一常量表 SYSTEM_RECEIVER_FLAGS",
            6,
            Regex("SYSTEM_RECEIVER_FLAGS\\.getValue").findAll(text).count()
        )
    }
}
