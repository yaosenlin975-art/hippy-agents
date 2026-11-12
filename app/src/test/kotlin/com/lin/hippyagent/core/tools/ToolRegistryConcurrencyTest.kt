package com.lin.hippyagent.core.tools

import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 回归测试：ToolRegistry 的注册表并发安全（M8）。
 *
 * 技能会在运行期动态注册工具，同时 Agent 在枚举/执行工具；容器若回退为普通
 * mutableMap/mutableSet，会抛 ConcurrentModificationException。
 */
class ToolRegistryConcurrencyTest {

    private class NamedTool(private val name: String) : Tool() {
        override val definition = ToolDefinition(
            name = name,
            description = "并发测试工具",
            parameters = emptyMap()
        )

        override suspend fun execute(arguments: Map<String, Any>): ToolResult =
            ToolResult(callId = name, success = true, output = name)
    }

    @Test
    fun `8 线程并发注册与读取不抛 ConcurrentModificationException`() = runBlocking {
        val registry = ToolRegistry()
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())

        val workers = (0 until 8).map { worker ->
            async(Dispatchers.Default) {
                repeat(200) { i ->
                    try {
                        registry.register(NamedTool("tool-$worker-$i"))
                        registry.getVisibleDefinitions()
                        registry.getAllDefinitions()
                        registry.getTool("tool-$worker-$i")
                        registry.unregister("tool-$worker-${(i + 1) % 200}")
                    } catch (t: Throwable) {
                        errors.add(t)
                    }
                }
            }
        }
        workers.awaitAll()

        assertTrue("并发注册/读取不得抛异常: ${errors.firstOrNull()}", errors.isEmpty())
    }
}
