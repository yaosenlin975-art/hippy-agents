package com.lin.hippyagent.core.model.routing

import com.lin.hippyagent.core.model.ModelCallRequest
import com.lin.hippyagent.core.model.ModelCallResponse
import com.lin.hippyagent.core.model.ModelChoice
import com.lin.hippyagent.core.model.ModelClient
import com.lin.hippyagent.core.model.ModelMessage
import com.lin.hippyagent.core.model.ModelStreamChunk
import kotlinx.coroutines.flow.Flow

/**
 * 测试用假 ModelClient：记录请求，按 handler 返回结果，不发真实网络请求。
 */
class FakeModelClient(
    private val handler: suspend (ModelCallRequest) -> ModelCallResponse = { error("unexpected chatCompletion call") }
) : ModelClient {

    val requests = mutableListOf<ModelCallRequest>()

    override suspend fun chatCompletion(request: ModelCallRequest): ModelCallResponse {
        requests.add(request)
        return handler(request)
    }

    override suspend fun chatCompletionStream(request: ModelCallRequest): Flow<ModelStreamChunk> =
        throw UnsupportedOperationException("streaming not used in routing tests")

    override suspend fun testConnection(): Result<Unit> = Result.failure(UnsupportedOperationException())

    override suspend fun listModels(): List<String> = emptyList()

    companion object {
        fun reply(content: String): ModelCallResponse = ModelCallResponse(
            id = "fake-response",
            choices = listOf(
                ModelChoice(index = 0, message = ModelMessage(role = "assistant", content = content))
            )
        )
    }
}
