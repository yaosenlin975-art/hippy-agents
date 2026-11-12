package com.lin.hippyagent.core.i18n

import com.lin.hippyagent.core.agent.task.ApprovalStatus

/**
 * core 层用户可见文案出口。
 *
 * core 不持有 Context，也不内置任何语言的文案：实现由应用层注入
 * （见 [com.lin.hippyagent.i18n.AndroidCoreStrings]），core 只依赖本接口。
 */
interface CoreStrings {
    fun taskStarted(): String
    fun stepFailed(errorMessage: String): String
    fun awaitingApproval(stepDescription: String): String
    fun approvalPrompt(stepDescription: String): String
    fun approvalPassed(): String
    fun approvalRejected(): String
    fun approvalModified(): String
    fun taskCancelled(): String
    fun taskCompleted(): String
    fun allStepsCompleted(): String

    fun taskCompletedTitle(taskTitle: String): String
    fun taskFailedTitle(taskTitle: String): String
    fun taskStatusChangeTitle(taskTitle: String): String

    fun approvalStatusName(status: ApprovalStatus): String
    fun approvalNotificationTitle(status: ApprovalStatus): String
    fun approvalNotificationBody(taskTitle: String, status: ApprovalStatus): String
    fun approvalTimeoutReason(): String

    fun storageExternal(): String
    fun storageInternal(): String
}
