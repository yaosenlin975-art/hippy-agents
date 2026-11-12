package com.lin.hippyagent.core.i18n

import com.lin.hippyagent.core.agent.task.ApprovalStatus

/** 单测用：[CoreStrings] 的固定英文桩，避免 core 测试依赖 Android Context。 */
object FakeCoreStrings : CoreStrings {
    override fun taskStarted() = "started"
    override fun stepFailed(errorMessage: String) = "step failed: $errorMessage"
    override fun awaitingApproval(stepDescription: String) = "awaiting approval: $stepDescription"
    override fun approvalPrompt(stepDescription: String) = "step requires approval: $stepDescription"
    override fun approvalPassed() = "approval granted"
    override fun approvalRejected() = "approval rejected by user"
    override fun approvalModified() = "modified by user"
    override fun taskCancelled() = "cancelled"
    override fun taskCompleted() = "task completed"
    override fun allStepsCompleted() = "all steps completed"
    override fun taskCompletedTitle(taskTitle: String) = "task completed: $taskTitle"
    override fun taskFailedTitle(taskTitle: String) = "task failed: $taskTitle"
    override fun taskStatusChangeTitle(taskTitle: String) = "task status changed: $taskTitle"
    override fun approvalStatusName(status: ApprovalStatus) = status.name.lowercase()
    override fun approvalNotificationTitle(status: ApprovalStatus) = "approval ${status.name.lowercase()}"
    override fun approvalNotificationBody(taskTitle: String, status: ApprovalStatus) =
        "task $taskTitle approval ${status.name.lowercase()}"
    override fun approvalTimeoutReason() = "approval timed out"
    override fun storageExternal() = "external storage"
    override fun storageInternal() = "internal storage"
}
