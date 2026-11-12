package com.lin.hippyagent.ui.task

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lin.hippyagent.core.agent.task.TaskApprovalService
import com.lin.hippyagent.core.agent.task.TaskDao
import com.lin.hippyagent.core.agent.task.TaskEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

class TaskDetailViewModel(
    private val dao: TaskDao,
    private val approvalService: TaskApprovalService?,
) : ViewModel() {

    private val _task = MutableStateFlow<TaskEntity?>(null)
    val task: StateFlow<TaskEntity?> = _task.asStateFlow()

    private var observeJob: Job? = null

    fun load(taskId: String) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            dao.observeAll()
                .map { tasks -> tasks.firstOrNull { it.id == taskId } }
                .distinctUntilChanged()
                .catch { Timber.e(it, "Failed to observe task $taskId") }
                .collect { _task.value = it }
        }
    }

    fun approve(nodeId: String) {
        val svc = approvalService ?: return
        viewModelScope.launch {
            runCatching { svc.approve(nodeId) }
                .onFailure { Timber.e(it, "Approve failed") }
        }
    }

    fun reject(nodeId: String, reason: String? = null) {
        val svc = approvalService ?: return
        viewModelScope.launch {
            runCatching { svc.reject(nodeId, reason) }
                .onFailure { Timber.e(it, "Reject failed") }
        }
    }
}
