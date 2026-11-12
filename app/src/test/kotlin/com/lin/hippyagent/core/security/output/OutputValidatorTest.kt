package com.lin.hippyagent.core.security.output

import com.lin.hippyagent.core.model.FunctionInfo
import com.lin.hippyagent.core.model.ModelCallResponse
import com.lin.hippyagent.core.model.ModelChoice
import com.lin.hippyagent.core.model.ModelMessage
import com.lin.hippyagent.core.model.ToolCallInfo
import com.lin.hippyagent.core.security.pii.PiiMasker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputValidatorTest {

    private fun response(vararg calls: ToolCallInfo, content: String = ""): ModelCallResponse =
        ModelCallResponse(
            id = "resp-1",
            choices = listOf(
                ModelChoice(
                    index = 0,
                    message = ModelMessage(
                        role = "assistant",
                        content = content,
                        toolCalls = if (calls.isEmpty()) null else calls.toList()
                    )
                )
            )
        )

    private fun call(name: String, arguments: String, id: String = "call-1") =
        ToolCallInfo(id = id, function = FunctionInfo(name = name, arguments = arguments))

    @Test
    fun `已注册工具且参数为 JSON 对象时通过`() {
        val result = OutputValidator(PiiMasker()).validate(
            response(call("read_file", """{"path":"/sdcard/a.txt"}""")),
            setOf("read_file")
        )

        assertTrue(result.valid)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun `工具名为空时报缺失 name`() {
        val result = OutputValidator(PiiMasker()).validate(
            response(call("", """{"path":"a"}""")),
            setOf("read_file")
        )

        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("missing 'name'") })
    }

    @Test
    fun `参数不是 JSON 对象时判非法`() {
        val validator = OutputValidator(PiiMasker())

        val notJson = validator.validate(response(call("read_file", "not-json")), setOf("read_file"))
        val jsonArray = validator.validate(response(call("read_file", "[1,2]")), setOf("read_file"))
        val jsonString = validator.validate(response(call("read_file", "\"text\"")), setOf("read_file"))

        assertFalse(notJson.valid)
        assertFalse(jsonArray.valid)
        assertFalse(jsonString.valid)
        assertTrue(notJson.errors.any { it.contains("not a JSON object") })
        assertTrue(jsonArray.errors.any { it.contains("not a JSON object") })
    }

    @Test
    fun `未注册工具被拒绝`() {
        val result = OutputValidator(PiiMasker()).validate(
            response(call("rm_rf", """{"path":"/"}""")),
            setOf("read_file")
        )

        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("tool not registered") })
    }

    @Test
    fun `多个问题会累积上报`() {
        val result = OutputValidator(PiiMasker()).validate(
            response(
                call("", "bad"),
                call("unknown_tool", """{"a":1}""", id = "call-2")
            ),
            setOf("read_file")
        )

        assertFalse(result.valid)
        assertTrue(result.errors.size >= 3)
    }

    @Test
    fun `正文中的 PII token 会被还原`() {
        val masker = PiiMasker()
        val masked = masker.mask("回电 13812345678")
        assertTrue(masked.contains("[PHONE_1]"))

        val result = OutputValidator(masker).validate(response(content = masked), emptySet())

        assertTrue(result.valid)
        assertEquals("回电 13812345678", result.sanitizedOutput)
    }

    @Test
    fun `无 choices 时通过且正文为空`() {
        val result = OutputValidator(PiiMasker()).validate(
            ModelCallResponse(id = "resp-empty", choices = emptyList()),
            emptySet()
        )

        assertTrue(result.valid)
        assertEquals("", result.sanitizedOutput)
    }
}
