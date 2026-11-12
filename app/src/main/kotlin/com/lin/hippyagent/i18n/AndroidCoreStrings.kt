package com.lin.hippyagent.i18n

import android.content.Context
import com.lin.hippyagent.R
import com.lin.hippyagent.core.agent.task.ApprovalStatus
import com.lin.hippyagent.core.i18n.CoreStrings

/**
 * [CoreStrings] 的 Android 实现：把 core 抛出的语义映射到 strings.xml。
 * 应用层（Koin）持有 Context，core 只拿到该接口。
 */
class AndroidCoreStrings(private val context: Context) : CoreStrings {

    override fun taskStarted(): String = context.getString(R.string.core_task_started)

    override fun stepFailed(errorMessage: String): String =
        context.getString(R.string.core_step_failed, errorMessage)

    override fun awaitingApproval(stepDescription: String): String =
        context.getString(R.string.core_awaiting_approval, stepDescription)

    override fun approvalPrompt(stepDescription: String): String =
        context.getString(R.string.core_approval_prompt, stepDescription)

    override fun approvalPassed(): String = context.getString(R.string.core_approval_passed)

    override fun approvalRejected(): String = context.getString(R.string.core_approval_rejected)

    override fun approvalModified(): String = context.getString(R.string.core_approval_modified)

    override fun taskCancelled(): String = context.getString(R.string.core_task_cancelled)

    override fun taskCompleted(): String = context.getString(R.string.core_task_completed)

    override fun allStepsCompleted(): String = context.getString(R.string.core_all_steps_completed)

    override fun taskCompletedTitle(taskTitle: String): String =
        context.getString(R.string.core_notif_task_completed_title, taskTitle)

    override fun taskFailedTitle(taskTitle: String): String =
        context.getString(R.string.core_notif_task_failed_title, taskTitle)

    override fun taskStatusChangeTitle(taskTitle: String): String =
        context.getString(R.string.core_notif_status_change_title, taskTitle)

    override fun approvalStatusName(status: ApprovalStatus): String = context.getString(
        when (status) {
            ApprovalStatus.APPROVED -> R.string.core_approval_status_approved
            ApprovalStatus.REJECTED -> R.string.core_approval_status_rejected
            ApprovalStatus.MODIFIED -> R.string.core_approval_status_modified
            ApprovalStatus.TIMEOUT -> R.string.core_approval_status_timeout
            ApprovalStatus.PENDING -> R.string.core_approval_status_pending
        }
    )

    override fun approvalNotificationTitle(status: ApprovalStatus): String =
        context.getString(R.string.core_approval_notif_title, approvalStatusName(status))

    override fun approvalNotificationBody(taskTitle: String, status: ApprovalStatus): String =
        context.getString(
            R.string.core_approval_notif_body,
            taskTitle,
            approvalStatusName(status)
        )

    override fun approvalTimeoutReason(): String =
        context.getString(R.string.core_approval_timeout_reason)

    override fun storageExternal(): String = context.getString(R.string.core_storage_external)

    override fun storageInternal(): String = context.getString(R.string.core_storage_internal)
}
