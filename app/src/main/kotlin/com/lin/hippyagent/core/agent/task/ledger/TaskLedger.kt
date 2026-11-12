package com.lin.hippyagent.core.agent.task.ledger

import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 任务台账状态机。
 * 参考 mercury-agent/src/core/work-ledger.ts：queued → running → delivered，进程被杀后按状态重放。
 */
enum class LedgerStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    DELIVERED,
    FAILED;

    val isTerminal: Boolean get() = this == DELIVERED || this == FAILED

    fun canTransitionTo(next: LedgerStatus): Boolean = when (this) {
        QUEUED -> next == RUNNING || next == PAUSED || next == FAILED
        RUNNING -> next == PAUSED || next == DELIVERED || next == FAILED
        PAUSED -> next == RUNNING || next == FAILED
        DELIVERED, FAILED -> false
    }
}

data class LedgerEntry(
    val id: String,
    /** 幂等键：requestId 或规范化消息 id。相同 workKey 只允许落一条。 */
    val workKey: String,
    val title: String,
    val status: LedgerStatus = LedgerStatus.QUEUED,
    /** 乐观并发版本号，每次成功写入 +1。 */
    val revision: Long = 0,
    val attempts: Int = 0,
    /** 前置任务 id：这些任务交付后才能开始本任务。 */
    val blockedBy: List<String> = emptyList(),
    val updatedAt: Long = 0
)

sealed class LedgerResult {
    data class Created(val entry: LedgerEntry) : LedgerResult()
    data class Updated(val entry: LedgerEntry) : LedgerResult()

    /** 同一 workKey 重复提交：返回已存在的那条，不重复落库、不覆盖。 */
    data class Duplicate(val entry: LedgerEntry) : LedgerResult()

    /** revision 不匹配（并发写/拿旧快照写）：不覆盖，返回当前值供调用方决定。 */
    data class Conflict(val current: LedgerEntry, val expectedRevision: Long) : LedgerResult()

    data class Rejected(val reason: RejectReason, val detail: String = "") : LedgerResult()

    enum class RejectReason {
        UNKNOWN_ENTRY,
        SELF_DEPENDENCY,
        DUPLICATE_DEPENDENCY,
        MISSING_BLOCKER,
        DEPENDENCY_CYCLE,
        ILLEGAL_TRANSITION
    }
}

/**
 * 任务台账：幂等写入 + revision CAS + 依赖图。
 *
 * 所有写路径经同一把 [Mutex] 串行化，保证「读版本 → 校验 → 写」是原子的；
 * 调用方拿旧 revision 写入会得到 [LedgerResult.Conflict]，而不是静默覆盖。
 */
class TaskLedger(private val clock: () -> Long = System::currentTimeMillis) {

    private val mutex = Mutex()
    private val entries = LinkedHashMap<String, LedgerEntry>()
    private val idByWorkKey = HashMap<String, String>()

    suspend fun submit(workKey: String, title: String): LedgerResult = mutex.withLock {
        require(workKey.isNotBlank()) { "workKey 不能为空" }
        val existingId = idByWorkKey[workKey]
        if (existingId != null) {
            val existing = entries[existingId]
            if (existing != null) {
                return@withLock LedgerResult.Duplicate(existing)
            }
            return@withLock LedgerResult.Rejected(LedgerResult.RejectReason.UNKNOWN_ENTRY, workKey)
        }
        val entry = LedgerEntry(
            id = UUID.randomUUID().toString(),
            workKey = workKey,
            title = title,
            updatedAt = clock()
        )
        entries[entry.id] = entry
        idByWorkKey[workKey] = entry.id
        LedgerResult.Created(entry)
    }

    /** 乐观写入：只有当前 revision 等于 [expectedRevision] 才落库。 */
    suspend fun update(
        id: String,
        expectedRevision: Long,
        transform: (LedgerEntry) -> LedgerEntry
    ): LedgerResult = mutex.withLock {
        val current = entries[id]
            ?: return LedgerResult.Rejected(LedgerResult.RejectReason.UNKNOWN_ENTRY, id)
        if (current.revision != expectedRevision) {
            return LedgerResult.Conflict(current, expectedRevision)
        }
        val next = transform(current).copy(
            revision = current.revision + 1,
            updatedAt = clock()
        )
        entries[id] = next
        LedgerResult.Updated(next)
    }

    suspend fun transition(id: String, expectedRevision: Long, next: LedgerStatus): LedgerResult =
        mutex.withLock {
            val current = entries[id]
                ?: return LedgerResult.Rejected(LedgerResult.RejectReason.UNKNOWN_ENTRY, id)
            if (current.revision != expectedRevision) {
                return LedgerResult.Conflict(current, expectedRevision)
            }
            if (!current.status.canTransitionTo(next)) {
                return LedgerResult.Rejected(
                    LedgerResult.RejectReason.ILLEGAL_TRANSITION,
                    "${current.status} -> $next"
                )
            }
            val updated = current.copy(
                status = next,
                attempts = if (next == LedgerStatus.RUNNING) current.attempts + 1 else current.attempts,
                revision = current.revision + 1,
                updatedAt = clock()
            )
            entries[id] = updated
            LedgerResult.Updated(updated)
        }

    /** 建立依赖边：id 依赖 blockerId。自环、重复、缺失、成环一律拒绝。 */
    suspend fun addDependency(id: String, blockerId: String): LedgerResult = mutex.withLock {
        val current = entries[id]
            ?: return LedgerResult.Rejected(LedgerResult.RejectReason.UNKNOWN_ENTRY, id)
        if (blockerId !in entries) {
            return LedgerResult.Rejected(LedgerResult.RejectReason.MISSING_BLOCKER, blockerId)
        }
        if (id == blockerId) {
            return LedgerResult.Rejected(LedgerResult.RejectReason.SELF_DEPENDENCY, id)
        }
        if (blockerId in current.blockedBy) {
            return LedgerResult.Rejected(LedgerResult.RejectReason.DUPLICATE_DEPENDENCY, blockerId)
        }
        if (dependsTransitively(blockerId, id)) {
            return LedgerResult.Rejected(
                LedgerResult.RejectReason.DEPENDENCY_CYCLE, "$blockerId -> $id"
            )
        }
        val updated = current.copy(
            blockedBy = current.blockedBy + blockerId,
            revision = current.revision + 1,
            updatedAt = clock()
        )
        entries[id] = updated
        LedgerResult.Updated(updated)
    }

    suspend fun get(id: String): LedgerEntry? = mutex.withLock { entries[id] }

    /** 启动重放：未终态的条目按更新时间顺序返回（queued/running/paused）。 */
    suspend fun pendingForReplay(): List<LedgerEntry> = mutex.withLock {
        entries.values
            .filter { !it.status.isTerminal }
            .sortedBy { it.updatedAt }
    }

    /** 快照导出（供持久化层落库）。 */
    suspend fun export(): List<LedgerEntry> = mutex.withLock { entries.values.toList() }

    /** 从持久化层恢复；workKey 索引同步重建。 */
    suspend fun restore(snapshot: List<LedgerEntry>) = mutex.withLock {
        entries.clear()
        idByWorkKey.clear()
        for (e in snapshot) {
            entries[e.id] = e
            idByWorkKey[e.workKey] = e.id
        }
    }

    /** from 是否（可传递地）依赖 target。用于加边前的成环检测。 */
    private fun dependsTransitively(from: String, target: String): Boolean {
        if (from == target) return true
        val seen = HashSet<String>()
        val stack = ArrayDeque<String>()
        stack.addLast(from)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (!seen.add(cur)) continue
            val node = entries[cur] ?: continue
            for (dep in node.blockedBy) {
                if (dep == target) return true
                stack.addLast(dep)
            }
        }
        return false
    }
}
