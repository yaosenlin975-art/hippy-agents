package com.lin.hippyagent.core.agent.task.ledger

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskLedgerTest {

    private suspend fun TaskLedger.create(workKey: String, title: String = "任务"): LedgerEntry =
        (submit(workKey, title) as LedgerResult.Created).entry

    @Test
    fun `同一 workKey 重复提交只落一条`() = runTest {
        val ledger = TaskLedger()
        val first = ledger.submit("msg-42", "整理周报") as LedgerResult.Created
        val second = ledger.submit("msg-42", "整理周报（重投）")

        assertTrue("重复提交应返回 Duplicate", second is LedgerResult.Duplicate)
        second as LedgerResult.Duplicate
        assertEquals("指向同一条台账", first.entry.id, second.entry.id)
        assertEquals("不得产生新版本", 0L, second.entry.revision)
        assertEquals("台账里只有一条", 1, ledger.export().size)
        assertEquals("标题不被重投覆盖", "整理周报", ledger.get(first.entry.id)!!.title)
    }

    @Test
    fun `并发写同一 revision 只有一个成功`() = runTest {
        val ledger = TaskLedger()
        val entry = ledger.create("w-1")
        val expected = entry.revision

        // 20 条协程在真实线程池上同时抢同一个 revision
        val results = withContext(Dispatchers.Default) {
            coroutineScope {
                (1..20).map { i ->
                    async { ledger.update(entry.id, expected) { it.copy(title = "T$i") } }
                }.awaitAll()
            }
        }

        assertEquals("恰好一个成功", 1, results.count { it is LedgerResult.Updated })
        assertEquals("其余全部冲突", 19, results.count { it is LedgerResult.Conflict })
        results.filterIsInstance<LedgerResult.Conflict>().forEach {
            assertEquals("冲突需回报期望版本", expected, it.expectedRevision)
        }

        val current = ledger.get(entry.id)!!
        assertEquals("只推进一个版本", expected + 1, current.revision)
        assertTrue(current.title.matches(Regex("T\\d+")))
    }

    @Test
    fun `旧 revision 写入被拒且不覆盖`() = runTest {
        val ledger = TaskLedger()
        val entry = ledger.create("w-2", "原始标题")

        val ok = ledger.update(entry.id, 0L) { it.copy(title = "新标题") }
        assertTrue(ok is LedgerResult.Updated)

        val stale = ledger.update(entry.id, 0L) { it.copy(title = "旧快照写入") }
        assertTrue("旧 revision 必须被拒", stale is LedgerResult.Conflict)
        assertEquals("不得静默覆盖", "新标题", ledger.get(entry.id)!!.title)
        assertEquals(1L, ledger.get(entry.id)!!.revision)
    }

    @Test
    fun `依赖环与自环被拒合法 DAG 可建`() = runTest {
        val ledger = TaskLedger()
        val a = ledger.create("a")
        val b = ledger.create("b")
        val c = ledger.create("c")

        assertTrue(ledger.addDependency(a.id, b.id) is LedgerResult.Updated)
        assertTrue(ledger.addDependency(b.id, c.id) is LedgerResult.Updated)

        val cycle = ledger.addDependency(c.id, a.id)
        assertTrue(cycle is LedgerResult.Rejected)
        assertEquals(LedgerResult.RejectReason.DEPENDENCY_CYCLE, (cycle as LedgerResult.Rejected).reason)

        val self = ledger.addDependency(a.id, a.id)
        assertEquals(
            LedgerResult.RejectReason.SELF_DEPENDENCY,
            (self as LedgerResult.Rejected).reason
        )

        val missing = ledger.addDependency(a.id, "no-such-id")
        assertEquals(
            LedgerResult.RejectReason.MISSING_BLOCKER,
            (missing as LedgerResult.Rejected).reason
        )

        val dup = ledger.addDependency(a.id, b.id)
        assertEquals(
            LedgerResult.RejectReason.DUPLICATE_DEPENDENCY,
            (dup as LedgerResult.Rejected).reason
        )

        val updated = ledger.get(a.id)!!
        assertEquals("合法边只记一次", listOf(b.id), updated.blockedBy)
    }

    @Test
    fun `重启后未完成项按状态恢复`() = runTest {
        val ledger = TaskLedger()
        val queued = ledger.create("q", "排队项")
        val running = (ledger.create("r", "运行项"))
        ledger.transition(running.id, 0L, LedgerStatus.RUNNING)
        val done = ledger.create("d", "已交付")
        ledger.transition(done.id, 0L, LedgerStatus.RUNNING)
        ledger.transition(done.id, 1L, LedgerStatus.DELIVERED)

        val snapshot = ledger.export()
        val restored = TaskLedger()
        restored.restore(snapshot)

        val replay = restored.pendingForReplay()
        assertEquals("未终态项全部恢复", setOf(queued.id, running.id), replay.map { it.id }.toSet())
        assertEquals(
            "运行项带着已尝试次数",
            1,
            replay.first { it.id == running.id }.attempts
        )

        // workKey 索引也要重建：重启后同一条消息再投一次不会重复落库
        val again = restored.submit("q", "排队项（重投）")
        assertTrue(again is LedgerResult.Duplicate)
        assertEquals(snapshot.size, restored.export().size)
    }

    @Test
    fun `非法状态迁移被拒`() = runTest {
        val ledger = TaskLedger()
        val entry = ledger.create("s")
        val illegal = ledger.transition(entry.id, 0L, LedgerStatus.DELIVERED)
        assertTrue(illegal is LedgerResult.Rejected)
        assertEquals(
            LedgerResult.RejectReason.ILLEGAL_TRANSITION,
            (illegal as LedgerResult.Rejected).reason
        )

        ledger.transition(entry.id, 0L, LedgerStatus.RUNNING)
        val second = ledger.transition(entry.id, 1L, LedgerStatus.RUNNING)
        assertEquals(
            LedgerResult.RejectReason.ILLEGAL_TRANSITION,
            (second as LedgerResult.Rejected).reason
        )
    }
}
