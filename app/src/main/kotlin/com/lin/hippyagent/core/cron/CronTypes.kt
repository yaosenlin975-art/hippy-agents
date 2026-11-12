package com.lin.hippyagent.core.cron

import kotlinx.serialization.Serializable

@Serializable
data class CronSchedule(
    val raw: String,
    val fieldCount: Int,
    @Serializable(with = NullableIntSetSerializer::class)
    val second: Set<Int>? = null,
    @Serializable(with = IntSetSerializer::class)
    val minute: Set<Int>,
    @Serializable(with = IntSetSerializer::class)
    val hour: Set<Int>,
    @Serializable(with = IntSetSerializer::class)
    val dayOfMonth: Set<Int>,
    @Serializable(with = IntSetSerializer::class)
    val month: Set<Int>,
    @Serializable(with = IntSetSerializer::class)
    val dayOfWeek: Set<Int>
)

enum class CronRunStatus { SUCCESS, FAILED, SKIPPED }

@Serializable
data class CronRunRecord(
    val id: String = com.lin.hippyagent.core.pool.FastId.next(),
    val taskId: String,
    val scheduledTime: Long,
    val actualFireTime: Long,
    val completedAt: Long? = null,
    val status: String = CronRunStatus.SUCCESS.name,
    val errorMessage: String? = null,
    val durationMs: Long = 0L
)

@Serializable
data class CronTask(
    val id: String = com.lin.hippyagent.core.pool.FastId.next(),
    val name: String,
    val cronExpression: String,
    val taskRef: String,
    val enabled: Boolean = true,
    val nextFireTime: Long = 0L,
    val lastRunId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val agentId: String = "",
    val sessionId: String = ""
)
