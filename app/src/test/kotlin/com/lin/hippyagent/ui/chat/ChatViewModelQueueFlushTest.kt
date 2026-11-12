package com.lin.hippyagent.ui.chat

import android.app.Application
import com.lin.hippyagent.core.agent.Agent
import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.core.agent.BuildPromptResult
import com.lin.hippyagent.core.agent.buildPrompt

import com.lin.hippyagent.core.agent.AgentProfile
import com.lin.hippyagent.core.agent.AgentState
import com.lin.hippyagent.core.agent.QueuedMessage
import com.lin.hippyagent.core.agent.StreamChunk
import com.lin.hippyagent.core.agent.processMessageStream
import com.lin.hippyagent.core.agent.session.SessionMessage
import com.lin.hippyagent.core.agent.session.SessionStore
import com.lin.hippyagent.data.repository.AgentRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Instant
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelQueueFlushTest {
    @Test
    fun queuedMessagesDrainOnDeliveryDispatcherInFifoOrderOnce() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val mainThread = Thread.currentThread()
        val processed = Collections.synchronizedList(mutableListOf<Pair<String, Thread>>())
        val buildPromptThreads = Collections.synchronizedList(mutableListOf<Thread>())
        val contentSlot = slot<String>()
        val queuedFlowFinished = CompletableDeferred<Unit>()
        var testDeliveryScope: CoroutineScope? = null
        val agent = mockk<Agent>(relaxed = true)
        val profile = AgentProfile(agentId = "agent-1", modelName = "test-model")
        every { agent.profileConfig } returns profile
        every { agent.state } returns MutableStateFlow(AgentState(agentId = "agent-1"))
        mockkStatic("com.lin.hippyagent.core.agent.AgentContextBuilderKt")
        coEvery { agent.buildPrompt(any(), any(), any(), any(), any()) } coAnswers {
            buildPromptThreads += Thread.currentThread()
            BuildPromptResult(mutableListOf())
        }
        mockkStatic("com.lin.hippyagent.core.agent.AgentStreamProcessorKt")
        every {
            agent.processMessageStream(
                any(), any(), capture(contentSlot), any(), any(), any(), any(), any(), any()
            )
        } answers {
            val content = contentSlot.captured
            flow {
                agent.buildPrompt(sessionId = "session-1")
                processed += content to Thread.currentThread()
                emit(StreamChunk.Content("reply"))
            }.onCompletion {
                if (content.startsWith("queued-")) queuedFlowFinished.complete(Unit)
            }
        }

        try {
            val app = mockk<Application>(relaxed = true)
            every { app.cacheDir } returns java.io.File("build/tmp/m7-queue-flush").apply { mkdirs() }
            val store = mockk<SessionStore>(relaxed = true)
            coEvery { store.addMessage(any(), any(), any(), any(), any()) } coAnswers {
                Result.success(
                    SessionMessage(
                        id = "queued-user",
                        sessionId = firstArg(),
                        role = secondArg(),
                        content = thirdArg(),
                        timestamp = Instant.now()
                    )
                )
            }
            coEvery { store.getMessages(any(), any(), any()) } returns Result.success(emptyList())
            val factory = mockk<AgentFactory>(relaxed = true)
            coEvery { factory.getAgent(any()) } returns agent
            val vm = ChatViewModel(
                context = app,
                sessionStore = store,
                agentFactory = factory,
                agentRepository = mockk<AgentRepository>(relaxed = true)
            )
            vm._uiState.value = vm._uiState.value.copy(sessionId = "session-1", agentId = "agent-1")
            vm.deliveryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            testDeliveryScope = vm.deliveryScope
            vm.messageQueue.enqueue(QueuedMessage(content = "queued-1", sessionId = "session-1", channelId = "console"))
            vm.messageQueue.enqueue(QueuedMessage(content = "queued-2", sessionId = "session-1", channelId = "console"))

            val directDelivery = vm.deliveryScope.launch {
                vm.deliverMessage(agent, "session-1", "direct", skipUserMessage = true)
            }
            directDelivery.join()
            testScheduler.advanceUntilIdle()
            queuedFlowFinished.await()
            vm.queuedMessageFlushMutex.withLock { }

            assertEquals(
                listOf("direct", "queued-1\n---\nqueued-2"),
                processed.map { it.first }
            )
            assertFalse(
                "direct and queued message processing must stay off Main",
                processed.any { it.second === mainThread }
            )
            assertFalse("buildPrompt must stay off Main", buildPromptThreads.any { it === mainThread })
        } finally {
            testDeliveryScope?.cancel()
            unmockkStatic("com.lin.hippyagent.core.agent.AgentStreamProcessorKt")
            unmockkStatic("com.lin.hippyagent.core.agent.AgentContextBuilderKt")
            Dispatchers.resetMain()
        }
    }
    @Test
    fun overlappingFlushRequestsSerializeAndPreserveQueueOrder() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val processed = Collections.synchronizedList(mutableListOf<String>())
        val contentSlot = slot<String>()
        val firstFlowStarted = CompletableDeferred<Unit>()
        val releaseFirstFlow = CompletableDeferred<Unit>()
        val queuedFlowsFinished = CompletableDeferred<Unit>()
        val queuedFlowCount = AtomicInteger()
        val activeQueuedFlows = AtomicInteger()
        val maxConcurrentQueuedFlows = AtomicInteger()
        val agent = mockk<Agent>(relaxed = true)
        every { agent.profileConfig } returns AgentProfile(agentId = "agent-1", modelName = "test-model")
        every { agent.state } returns MutableStateFlow(AgentState(agentId = "agent-1"))
        mockkStatic("com.lin.hippyagent.core.agent.AgentStreamProcessorKt")
        every {
            agent.processMessageStream(
                any(), any(), capture(contentSlot), any(), any(), any(), any(), any(), any()
            )
        } answers {
            val content = contentSlot.captured
            flow {
                val active = activeQueuedFlows.incrementAndGet()
                maxConcurrentQueuedFlows.updateAndGet { maxOf(it, active) }
                try {
                    processed += content
                    if (content == "queued-1") {
                        firstFlowStarted.complete(Unit)
                        releaseFirstFlow.await()
                    }
                    emit(StreamChunk.Content("reply"))
                } finally {
                    activeQueuedFlows.decrementAndGet()
                }
            }.onCompletion {
                if (queuedFlowCount.incrementAndGet() == 2) queuedFlowsFinished.complete(Unit)
            }
        }

        val app = mockk<Application>(relaxed = true)
        every { app.cacheDir } returns java.io.File("build/tmp/m7-queue-flush-mutex").apply { mkdirs() }
        val store = mockk<SessionStore>(relaxed = true)
        coEvery { store.addMessage(any(), any(), any(), any(), any()) } coAnswers {
            Result.success(
                SessionMessage(
                    id = "queued-user",
                    sessionId = firstArg(),
                    role = secondArg(),
                    content = thirdArg(),
                    timestamp = Instant.now()
                )
            )
        }
        coEvery { store.getMessages(any(), any(), any()) } returns Result.success(emptyList())
        val factory = mockk<AgentFactory>(relaxed = true)
        coEvery { factory.getAgent(any()) } returns agent
        val vm = ChatViewModel(
            context = app,
            sessionStore = store,
            agentFactory = factory,
            agentRepository = mockk<AgentRepository>(relaxed = true)
        )
        vm._uiState.value = vm._uiState.value.copy(sessionId = "session-1", agentId = "agent-1")
        vm.deliveryScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        vm.messageQueue.enqueue(QueuedMessage(content = "queued-1", sessionId = "session-1", channelId = "console"))

        try {
            vm.flushQueuedMessages()
            testScheduler.runCurrent()
            firstFlowStarted.await()

            vm.messageQueue.enqueue(QueuedMessage(content = "queued-2", sessionId = "session-1", channelId = "console"))
            vm.flushQueuedMessages()
            testScheduler.runCurrent()
            assertEquals("second flush must wait for the first drain", listOf("queued-1"), processed.toList())

            releaseFirstFlow.complete(Unit)
            testScheduler.advanceUntilIdle()
            queuedFlowsFinished.await()

            assertEquals(listOf("queued-1", "queued-2"), processed.toList())
            assertEquals(1, maxConcurrentQueuedFlows.get())
            assertEquals(0, vm.messageQueue.size())
        } finally {
            vm.deliveryScope.cancel()
            unmockkStatic("com.lin.hippyagent.core.agent.AgentStreamProcessorKt")
            Dispatchers.resetMain()
        }
    }

}
