package com.lin.hippyagent.core.accessibility

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 截图位图配置回归：ImageReader 以 RGBA_8888 取帧时，Bitmap 必须是 ARGB_8888。
 *
 * 这里是源码级断言而非运行时断言：Bitmap / ImageReader 在 JVM 单测里是 android.jar 桩，
 * 真实像素通道无法验证；能验证且值得验证的是「配置没有再次退回 RGB_565」。
 */
class ScreenshotBitmapConfigTest {

    private val sourceDir: File = listOf(
        File("src/main/kotlin/com/lin/hippyagent/core/accessibility"),
        File("app/src/main/kotlin/com/lin/hippyagent/core/accessibility")
    ).first { it.isDirectory }

    @Test
    fun `RGBA_8888 取帧的截图路径使用 ARGB_8888 位图`() {
        for (name in listOf("ScreenObserver.kt", "ScreenFrameSampler.kt", "VlmProvider.kt")) {
            val text = File(sourceDir, name).readText()
            assertTrue("$name 应声明 PixelFormat.RGBA_8888 取帧", text.contains("RGBA_8888"))
            assertFalse("$name 不应再使用 Bitmap.Config.RGB_565", text.contains("Bitmap.Config.RGB_565"))
            assertTrue("$name 应使用 Bitmap.Config.ARGB_8888", text.contains("Bitmap.Config.ARGB_8888"))
        }
    }
}
