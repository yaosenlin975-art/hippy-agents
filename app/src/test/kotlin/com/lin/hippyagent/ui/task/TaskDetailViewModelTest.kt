package com.lin.hippyagent.ui.task

import com.lin.hippyagent.core.agent.task.TaskDao
import com.lin.hippyagent.core.agent.task.TaskEntity
import com.lin.hippyagent.core.agent.task.TaskStatus
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskDetailViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun task(id: String, status: TaskStatus): TaskEntity {
        val entity = mockk<TaskEntity>(relaxed = true)
        every { entity.id } returns id
        every { entity.status } returns status
        return entity
    }

    @Test
    fun `任务状态变化后详情自动刷新`() {
        val flow = MutableStateFlow(listOf(task("t1", TaskStatus.RUNNING)))
        val dao = mockk<TaskDao>(relaxed = true)
        every { dao.observeAll() } returns flow

        val viewModel = TaskDetailViewModel(dao, null)
        viewModel.load("t1")

        assertEquals(TaskStatus.RUNNING, viewModel.task.value?.status)

        flow.value = listOf(task("t1", TaskStatus.COMPLETED))

        assertEquals(TaskStatus.COMPLETED, viewModel.task.value?.status)
    }

    @Test
    fun `重复 load 只保留最后一次订阅`() {
        val flow = MutableStateFlow(listOf(task("t1", TaskStatus.RUNNING)))
        val dao = mockk<TaskDao>(relaxed = true)
        every { dao.observeAll() } returns flow

        val viewModel = TaskDetailViewModel(dao, null)
        viewModel.load("t1")
        viewModel.load("t1")

        assertEquals(1, flow.subscriptionCount.value)
        assertEquals(TaskStatus.RUNNING, viewModel.task.value?.status)
    }
}
