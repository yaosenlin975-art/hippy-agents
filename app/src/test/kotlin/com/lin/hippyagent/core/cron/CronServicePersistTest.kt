package com.lin.hippyagent.core.cron

import android.content.Context
import androidx.work.WorkManager
import com.lin.hippyagent.core.agent.task.TaskExecutionEngine
import com.lin.hippyagent.core.scheduler.ScheduledTask
import com.lin.hippyagent.core.scheduler.ScheduledTaskStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * CronService 持久化回归：scheduleTask 必须透传 agentId/sessionId，
 * update 已有记录时不得用空串覆盖 UI 已写入的字段。
 */
class CronServicePersistTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var taskStore: ScheduledTaskStore
    private lateinit var runLog: CronRunLog
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        val filesDir = tmp.newFolder("files")
        val context = mockk<Context>()
        every { context.filesDir } returns filesDir
        workManager = mockk(relaxed = true)
        taskStore = ScheduledTaskStore(context)
        runLog = CronRunLog(context)
    }

    @Test
    fun scheduleTask_persistsAgentAndSession() = runTest {
        val service = CronService(this, workManager, runLog, taskStore)

        val nextMs = service.scheduleTask(
            CronTask(
                id = "c1",
                name = "每日提醒",
                cronExpression = "0 9 * * *",
                taskRef = "提醒我喝水",
                agentId = "agent-1",
                sessionId = "session-1"
            )
        )

        assertTrue(nextMs > 0L)
        val stored = taskStore.getById("c1")!!
        assertEquals("agent-1", stored.agentId)
        assertEquals("session-1", stored.sessionId)
    }

    @Test
    fun scheduleTask_doesNotWipeExistingUiFields() = runTest {
        taskStore.insert(
            ScheduledTask(
                id = "c2",
                name = "ui-name",
                query = "old-query",
                cron = "0 9 * * *",
                isoTimestamp = "2026-11-12T09:00",
                originalNlText = "每天早上九点",
                nextFireTime = 1L,
                enabled = true,
                agentId = "agent-9",
                sessionId = "session-9",
                silentMode = true
            )
        )
        val service = CronService(this, workManager, runLog, taskStore)

        service.scheduleTask(
            CronTask(
                id = "c2",
                name = "new-name",
                cronExpression = "0 10 * * *",
                taskRef = "new-query",
                enabled = true
            )
        )

        val stored = taskStore.getById("c2")!!
        // 空 agentId/sessionId 不得覆盖已有值
        assertEquals("agent-9", stored.agentId)
        assertEquals("session-9", stored.sessionId)
        // CronTask 不承载的字段也必须保留
        assertTrue(stored.silentMode)
        assertEquals("2026-11-12T09:00", stored.isoTimestamp)
        assertEquals("每天早上九点", stored.originalNlText)
        // 本服务负责的字段正常更新
        assertEquals("0 10 * * *", stored.cron)
        assertEquals("new-name", stored.name)
    }

    @Test
    fun handleFire_withPersistedAgent_enqueuesAndLogsSuccess() = runTest {
        val engine = mockk<TaskExecutionEngine>(relaxed = true)
        coEvery { engine.enqueueTask(any(), any(), any(), any(), any()) } returns "task-1"
        val service = CronService(this, workManager, runLog, taskStore, engine)

        service.scheduleTask(
            CronTask(
                id = "c3",
                name = "触发任务",
                cronExpression = "0 9 * * *",
                taskRef = "do it",
                agentId = "agent-1",
                sessionId = "session-1"
            )
        )
        val outcome = service.handleFire("c3")

        assertFalse(outcome.skipped)
        coVerify { engine.enqueueTask("do it", any(), "agent-1", "session-1", any()) }
        val records = runLog.getByTask("c3")
        assertEquals(1, records.size)
        assertEquals(CronRunStatus.SUCCESS.name, records.first().status)
    }

    @Test
    fun handleFire_withBlankAgent_logsFailureWithTaskId() = runTest {
        val engine = mockk<TaskExecutionEngine>(relaxed = true)
        val service = CronService(this, workManager, runLog, taskStore, engine)
        taskStore.insert(
            ScheduledTask(
                id = "c4",
                name = "no-agent",
                query = "q",
                cron = "0 9 * * *",
                isoTimestamp = "",
                originalNlText = "q"
            )
        )

        service.handleFire("c4")

        coVerify(exactly = 0) { engine.enqueueTask(any(), any(), any(), any(), any()) }
        val records = runLog.getByTask("c4")
        assertEquals(1, records.size)
        assertEquals(CronRunStatus.FAILED.name, records.first().status)
    }
}
