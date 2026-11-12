package com.lin.hippyagent.core.agent.collaboration

import timber.log.Timber
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class TriggerTicket(
    val ticketId: String,
    val agentId: String,
    val groupId: String,
    val sessionLockId: String,
    val priority: TriggerPriority,
    val acquiredAt: Long,
    val timeoutMs: Long = 30_000L
)

enum class TriggerPriority {
    USER_DIRECT, AI_MENTION, USER_BROADCAST, AI_SILENT
}

sealed class AcquireResult {
    data class Granted(val ticket: TriggerTicket) : AcquireResult()
    data class Denied(val reason: String, val lockedBy: String, val message: String) : AcquireResult()
}

class ParallelArbitrator {

    private val activeTickets = ConcurrentHashMap<String, MutableSet<String>>()
    private val lockTimestamps = ConcurrentHashMap<String, Long>()
    private val sessionLocks = ConcurrentHashMap<String, String>()
    private val ticketToSessionLock = ConcurrentHashMap<String, String>()
    private val ticketPriorities = ConcurrentHashMap<String, TriggerPriority>()

    private fun canPreempt(incoming: TriggerPriority, current: TriggerPriority): Boolean {
        return when (incoming) {
            TriggerPriority.USER_DIRECT -> true
            TriggerPriority.USER_BROADCAST -> current == TriggerPriority.AI_MENTION || current == TriggerPriority.AI_SILENT
            TriggerPriority.AI_MENTION -> current == TriggerPriority.AI_SILENT
            TriggerPriority.AI_SILENT -> false
        }
    }

    fun acquire(
        agentId: String,
        groupId: String,
        sessionLockId: String,
        priority: TriggerPriority
    ): AcquireResult {
        if (lockTimestamps.size > 1000) {
            evictExpired()
        }

        // 读改写收敛为「putIfAbsent 原子占位 + 有限重试」，避免并发时两个 agent 同时看到空锁
        repeat(3) {
            val existingHolder = sessionLocks[sessionLockId]
            if (existingHolder == null) {
                if (sessionLocks.putIfAbsent(sessionLockId, agentId) != null) return@repeat
                return register(agentId, groupId, sessionLockId, priority)
            }
            if (existingHolder == agentId) {
                return register(agentId, groupId, sessionLockId, priority)
            }
            val currentPriority = currentPriorityOf(sessionLockId)
            if (canPreempt(priority, currentPriority)) {
                Timber.d("${priority.name} preemption: $agentId takes lock from $existingHolder (was ${currentPriority.name}) on session $sessionLockId")
                releaseForSession(sessionLockId)
                // 下一轮用 putIfAbsent 重新占位，抢不到就重新判断
                return@repeat
            }
            return AcquireResult.Denied(
                reason = "SESSION_LOCKED",
                lockedBy = existingHolder,
                message = "Session $sessionLockId is locked by $existingHolder (priority ${currentPriority.name}, cannot preempt with ${priority.name})"
            )
        }

        val holder = sessionLocks[sessionLockId] ?: ""
        return AcquireResult.Denied(
            reason = "SESSION_LOCKED",
            lockedBy = holder,
            message = "Session $sessionLockId is locked by $holder"
        )
    }

    private fun currentPriorityOf(sessionLockId: String): TriggerPriority {
        val holderTicketId = ticketToSessionLock.entries
            .firstOrNull { it.value == sessionLockId }?.key
        return holderTicketId?.let { ticketPriorities[it] } ?: TriggerPriority.AI_SILENT
    }

    /** 登记票据（共享状态全部 ConcurrentHashMap，单次写入互不覆盖） */
    private fun register(
        agentId: String,
        groupId: String,
        sessionLockId: String,
        priority: TriggerPriority
    ): AcquireResult {
        val ticket = TriggerTicket(
            ticketId = UUID.randomUUID().toString(),
            agentId = agentId,
            groupId = groupId,
            sessionLockId = sessionLockId,
            priority = priority,
            acquiredAt = System.currentTimeMillis()
        )

        activeTickets.getOrPut(groupId) { ConcurrentHashMap.newKeySet() }.add(ticket.ticketId)
        lockTimestamps[ticket.ticketId] = ticket.acquiredAt
        sessionLocks.putIfAbsent(sessionLockId, agentId)
        ticketToSessionLock[ticket.ticketId] = sessionLockId
        ticketPriorities[ticket.ticketId] = priority

        Timber.d("Ticket acquired: ${ticket.ticketId} agent=$agentId group=$groupId priority=$priority")
        return AcquireResult.Granted(ticket)
    }

    fun release(ticketId: String) {
        activeTickets.values.forEach { it.remove(ticketId) }
        lockTimestamps.remove(ticketId)
        ticketPriorities.remove(ticketId)

        val sessionLockId = ticketToSessionLock.remove(ticketId)
        if (sessionLockId != null) {
            val stillHeld = ticketToSessionLock.values.contains(sessionLockId)
            if (!stillHeld) {
                sessionLocks.remove(sessionLockId)
            }
        }

        Timber.d("Ticket released: $ticketId")
    }

    fun releaseForSession(sessionLockId: String) {
        val ticketsToRelease = ticketToSessionLock.entries
            .filter { it.value == sessionLockId }
            .map { it.key }

        ticketsToRelease.forEach { ticketId ->
            activeTickets.values.forEach { it.remove(ticketId) }
            lockTimestamps.remove(ticketId)
            ticketPriorities.remove(ticketId)
            ticketToSessionLock.remove(ticketId)
        }
        sessionLocks.remove(sessionLockId)

        Timber.d("Released ${ticketsToRelease.size} tickets for session: $sessionLockId")
    }

    fun evictExpired() {
        val now = System.currentTimeMillis()
        val expiredTicketIds = lockTimestamps.entries
            .filter { now - it.value >= 30_000L }
            .map { it.key }

        expiredTicketIds.forEach { ticketId ->
            activeTickets.values.forEach { it.remove(ticketId) }
            lockTimestamps.remove(ticketId)
            ticketPriorities.remove(ticketId)

            val sessionLockId = ticketToSessionLock.remove(ticketId)
            if (sessionLockId != null) {
                val stillHeld = ticketToSessionLock.values.contains(sessionLockId)
                if (!stillHeld) {
                    sessionLocks.remove(sessionLockId)
                }
            }
        }

        if (expiredTicketIds.isNotEmpty()) {
            Timber.d("Evicted ${expiredTicketIds.size} expired tickets")
        }
    }

    fun cleanup(groupId: String) {
        val tickets = activeTickets.remove(groupId) ?: emptySet()
        tickets.forEach { ticketId ->
            lockTimestamps.remove(ticketId)
            ticketPriorities.remove(ticketId)
            val sessionLockId = ticketToSessionLock.remove(ticketId)
            if (sessionLockId != null) {
                val stillHeld = ticketToSessionLock.values.contains(sessionLockId)
                if (!stillHeld) {
                    sessionLocks.remove(sessionLockId)
                }
            }
        }
        Timber.d("Cleaned up arbitration state for group: $groupId (${tickets.size} tickets)")
    }
}
