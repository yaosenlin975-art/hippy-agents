package com.lin.hippyagent.ui.conversation

import android.content.Context
import android.content.SharedPreferences
import com.lin.hippyagent.core.agent.Agent
import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.core.agent.AgentProfile
import com.lin.hippyagent.core.agent.AgentState
import com.lin.hippyagent.core.agent.AgentStatus
import com.lin.hippyagent.core.agent.SessionState
import com.lin.hippyagent.core.agent.collaboration.GroupInfo
import com.lin.hippyagent.core.agent.collaboration.GroupRegistry
import com.lin.hippyagent.core.agent.session.SessionGroupDao
import com.lin.hippyagent.core.agent.session.SessionStore
import com.lin.hippyagent.core.agent.session.UnreadSummary
import com.lin.hippyagent.data.repository.AgentRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ConversationListViewModelAgentStateTest {
    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `reload reconnects to the replacement Agent and ignores the old state`() = runBlocking {
        val oldState = MutableStateFlow(activeState(AgentStatus.THINKING))
        val newState = MutableStateFlow(activeState(AgentStatus.EXECUTING_TOOL))
        val oldAgent = mockk<Agent> { every { state } returns oldState.asStateFlow() }
        val newAgent = mockk<Agent> { every { state } returns newState.asStateFlow() }
        var currentAgent = oldAgent
        val factory = mockk<AgentFactory>(relaxed = true)
        coEvery { factory.getAgent("agent-1") } coAnswers { currentAgent }
        val profiles = MutableStateFlow(mapOf("agent-1" to AgentProfile(agentId = "agent-1")))
        val viewModel = createViewModel(profiles, factory)
        mainDispatcher.scheduler.advanceUntilIdle()

        assertEquals(AgentStatus.THINKING, viewModel.uiState.value.sessionStatuses["session-1"])

        currentAgent = newAgent
        profiles.value = mapOf("agent-1" to AgentProfile(agentId = "agent-1", name = "reloaded"))
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(AgentStatus.EXECUTING_TOOL, viewModel.uiState.value.sessionStatuses["session-1"])

        oldState.value = activeState(AgentStatus.IDLE)
        assertEquals(AgentStatus.EXECUTING_TOOL, viewModel.uiState.value.sessionStatuses["session-1"])

        newState.value = activeState(AgentStatus.IDLE)
        assertNull(viewModel.uiState.value.sessionStatuses["session-1"])
    }

    @Test
    fun `removing an Agent cancels its state collector`() = runBlocking {
        val state = MutableStateFlow(activeState(AgentStatus.THINKING))
        val agent = mockk<Agent>()
        every { agent.state } returns state.asStateFlow()
        val factory = mockk<AgentFactory>(relaxed = true)
        coEvery { factory.getAgent("agent-1") } returns agent
        val profiles = MutableStateFlow(mapOf("agent-1" to AgentProfile(agentId = "agent-1")))
        val viewModel = createViewModel(profiles, factory)
        mainDispatcher.scheduler.advanceUntilIdle()
        assertEquals(AgentStatus.THINKING, viewModel.uiState.value.sessionStatuses["session-1"])

        profiles.value = emptyMap()
        mainDispatcher.scheduler.advanceUntilIdle()
        val stateAfterRemoval = viewModel.uiState.value

        state.value = activeState(AgentStatus.ERROR)
        assertEquals(stateAfterRemoval, viewModel.uiState.value)
    }

    private fun createViewModel(
        profiles: MutableStateFlow<Map<String, AgentProfile>>,
        agentFactory: AgentFactory
    ): ConversationListViewModel {
        val agentRepository = mockk<AgentRepository>(relaxed = true)
        every { agentRepository.getProfiles() } returns profiles
        every { agentRepository.loadAgentProfiles() } returns flowOf(emptyMap())

        val sessionStore = mockk<SessionStore>(relaxed = true)
        every { sessionStore.observeSessions() } returns flowOf(emptyList())
        every { sessionStore.observeUnreadSummary() } returns flowOf(UnreadSummary(0, false, emptyMap()))
        coEvery { sessionStore.getAllSessions() } returns Result.success(emptyList())

        val groupRegistry = mockk<GroupRegistry>(relaxed = true)
        every { groupRegistry.groupsFlow } returns MutableStateFlow<List<GroupInfo>>(emptyList())
        val sessionGroupDao = mockk<SessionGroupDao>(relaxed = true)
        coEvery { sessionGroupDao.getAll() } returns emptyList()
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.getInt(any(), any()) } returns 60

        return ConversationListViewModel(
            context = mockk<Context>(relaxed = true),
            sessionStore = sessionStore,
            agentRepository = agentRepository,
            agentFactory = agentFactory,
            groupRegistry = groupRegistry,
            sessionGroupDao = sessionGroupDao,
            prefs = prefs
        )
    }

    private fun activeState(status: AgentStatus) = AgentState(
        agentId = "agent-1",
        sessionStates = mapOf("session-1" to SessionState(status = status))
    )
}
