package com.lin.hippyagent.ui.settings

import com.lin.hippyagent.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 端侧模型分区死按钮收口回归（卡 20142b92，方案 B：按设计剔除）。
 *
 * 本模块没有 Robolectric / Compose UI 测试基座（`ui-test-junit4` 只在 androidTest，需真机），
 * 因此用编译产物级断言代替组合树快照：
 * 1) 入口 composable 编译后的方法名不再出现在 `ModelProviderScreenKt`；
 * 2) 其按钮文案资源字段不再出现在 `R.string`。
 * 两者都不存在时，该入口不可能再被组合进界面。
 */
class ModelProviderOnDeviceEntryRemovedTest {

    @Test
    fun `端侧模型分区入口不再存在于组合树`() {
        val screenClass = Class.forName("com.lin.hippyagent.ui.settings.ModelProviderScreenKt")
        val methodNames = screenClass.declaredMethods.map { it.name }

        assertFalse(
            "OnDeviceModelsSection 应已删除：$methodNames",
            methodNames.any { it.contains("OnDeviceModelsSection") }
        )
        assertFalse(
            "OnDeviceModelCard 应已删除：$methodNames",
            methodNames.any { it.contains("OnDeviceModelCard") }
        )
        assertTrue(
            "端侧路由配置区不得被误删：$methodNames",
            methodNames.any { it.contains("OnDeviceRoutingConfigSection") }
        )

        val stringFields = R.string::class.java.declaredFields.map { it.name }
        assertFalse("ondevice_add_custom_model 资源应已删除", stringFields.contains("ondevice_add_custom_model"))
        assertFalse("ondevice_models_section 资源应已删除", stringFields.contains("ondevice_models_section"))
        assertFalse("ondevice_models_desc 资源应已删除", stringFields.contains("ondevice_models_desc"))
        assertFalse("ondevice_not_downloaded 资源应已删除", stringFields.contains("ondevice_not_downloaded"))
        assertFalse("ondevice_downloaded 资源应已删除", stringFields.contains("ondevice_downloaded"))
        assertTrue("端侧路由配置资源应保留", stringFields.contains("ondevice_routing_section"))
    }
}
