package com.lin.hippyagent.core.cron

import android.content.Context
import androidx.work.WorkManager
import com.lin.hippyagent.core.agent.task.TaskExecutionEngine
import com.lin.hippyagent.core.scheduler.ScheduledTaskStore
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * CronService 锁粒度：runTask 必须在全局锁外执行，触发期间 scheduleTask 不被阻塞；
 * 同一任务并发触发只执行一次。
 */
class CronServiceLockScopeTest {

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
    fun scheduleTask_duringExecution_returnsWithin100ms() = runBlocking {
        val engineStarted = CountDownLatch(1)
        val releaseEngine = CountDownLatch(1)
        val engine = mockk<TaskExecutionEngine>(relaxed = true)
        coEvery { engine.enqueueTask(any(), any(), any(), any(), any()) } coAnswers {
            engineStarted.countDown()
            releaseEngine.await(5, TimeUnit.SECONDS)
            "task-x"
        }
        val service = CronService(this, workManager, runLog, taskStore, engine)
        service.scheduleTask(
            CronTask(
                id = "c-lock",
                name = "长任务",
                cronExpression = "0 9 * * *",
                taskRef = "do it",
                agentId = "agent-1"
            )
        )

        val firing = launch(Dispatchers.Default) { service.handleFire("c-lock") }
        assertTrue("任务应已进入执行", engineStarted.await(5, TimeUnit.SECONDS))

        val start = System.nanoTime()
        service.scheduleTask(
            CronTask(
                id = "c-new",
                name = "并发新增",
                cronExpression = "0 10 * * *",
                taskRef = "new",
                agentId = "agent-2"
            )
        )
        val elapsedMs = (System.nanoTime() - start) / 1_000_000

        releaseEngine.countDown()
        firing.join()

        assertTrue("任务执行中 scheduleTask 应在 100ms 内返回，实测 ${elapsedMs}ms", elapsedMs < 100)
    }

    @Test
    fun handleFire_concurrentSameTask_runsOnlyOnce() = runBlocking {
        val calls = AtomicInteger(0)
        val engineStarted = CountDownLatch(1)
        val releaseEngine = CountDownLatch(1)
        val engine = mockk<TaskExecutionEngine>(relaxed = true)
        coEvery { engine.enqueueTask(any(), any(), any(), any(), any()) } coAnswers {
            calls.incrementAndGet()
            engineStarted.countDown()
            releaseEngine.await(5, TimeUnit.SECONDS)
            "task-y"
        }
        val service = CronService(this, workManager, runLog, taskStore, engine)
        service.scheduleTask(
            CronTask(
                id = "c-once",
                name = "去重",
                cronExpression = "0 9 * * *",
                taskRef = "q",
                agentId = "agent-1"
            )
        )

        val first = async(Dispatchers.Default) { service.handleFire("c-once") }
        assertTrue("首次触发应已进入执行", engineStarted.await(5, TimeUnit.SECONDS))

        val second = service.handleFire("c-once")
        releaseEngine.countDown()
        first.await()

        assertTrue("同一任务并发触发第二次必须跳过", second.skipped)
        assertEquals("任务体只应执行一次", 1, calls.get())
    }
}
