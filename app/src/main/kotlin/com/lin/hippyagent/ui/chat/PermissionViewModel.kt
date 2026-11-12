package com.lin.hippyagent.ui.chat

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import com.lin.hippyagent.core.accessibility.ActionApprover
import com.lin.hippyagent.core.accessibility.ApprovalRequest
import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.core.chat.ChatTurn
import com.lin.hippyagent.core.chat.PermissionType
import com.lin.hippyagent.core.security.PermissionManager
import com.lin.hippyagent.core.security.ShellPermissionPlanner
import com.lin.hippyagent.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

@Immutable
data class PermissionUiState(
    val pendingPermissionCommand: String? = null,
    /** 「始终允许」将要写入的命令前缀规则（如 `git status *`）；opaque 命令为 null。 */
    val pendingAlwaysAllowPrefix: String? = null,
    val missingPermissions: List<String> = emptyList()
)

class PermissionViewModel(
    private val actionApprover: ActionApprover,
    private val agentFactory: AgentFactory,
    private val permissionManager: PermissionManager,
    private val application: Application
) : ViewModel() {

    private val _uiState = MutableStateFlow(PermissionUiState())
    val uiState: StateFlow<PermissionUiState> = _uiState.asStateFlow()

    val pendingApprovalRequest: StateFlow<ApprovalRequest?> = actionApprover.pendingRequest

    var onAddPermissionTurn: ((ChatTurn.PermissionTurn) -> Unit)? = null
    var onResolvePermissionTurns: (() -> Unit)? = null
    var deliveryScopeProvider: (() -> CoroutineScope)? = null

    fun handlePermissionNeeded(command: String) {
        val permType = if (command.startsWith("CUSTOM_TOOL_PERM:")) {
            PermissionType.CUSTOM_TOOL
        } else {
            PermissionType.SHELL_COMMAND
        }
        val title = if (permType == PermissionType.CUSTOM_TOOL) {
            application.getString(R.string.permission_custom_tool_title)
        } else {
            application.getString(R.string.permission_shell_title)
        }
        val desc = if (permType == PermissionType.CUSTOM_TOOL) {
            command.removePrefix("CUSTOM_TOOL_PERM:")
        } else {
            application.getString(R.string.permission_shell_desc)
        }
        val permTurn = ChatTurn.PermissionTurn(
            id = "perm_${System.currentTimeMillis()}",
            title = title,
            description = desc,
            permissionType = permType,
            pendingCommand = command,
            isResolved = false
        )
        _uiState.update {
            it.copy(
                pendingPermissionCommand = command,
                pendingAlwaysAllowPrefix = alwaysAllowPrefixFor(command)
            )
        }
        onAddPermissionTurn?.invoke(permTurn)
    }

    fun approvePermissionOnce(sessionId: String, agentId: String) {
        val command = _uiState.value.pendingPermissionCommand ?: return
        if (command.startsWith("CUSTOM_TOOL_PERM:")) {
            val scope = deliveryScopeProvider?.invoke() ?: return
            scope.launch {
                val permKeys = command.removePrefix("CUSTOM_TOOL_PERM:").split(",").map { it.trim() }
                permissionManager.approveCustomToolPermission(permKeys, persistent = false)
            }
        } else {
            val scope = deliveryScopeProvider?.invoke() ?: return
            scope.launch {
                try {
                    permissionManager.addTempScope("/tmp", read = true, write = true)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to add temp scope")
                }
            }
        }
        resolvePermissionTurn(sessionId, agentId)
    }

    fun approvePermissionAlways(sessionId: String, agentId: String) {
        val command = _uiState.value.pendingPermissionCommand ?: return
        if (command.startsWith("CUSTOM_TOOL_PERM:")) {
            val scope = deliveryScopeProvider?.invoke() ?: return
            scope.launch {
                val permKeys = command.removePrefix("CUSTOM_TOOL_PERM:").split(",").map { it.trim() }
                permissionManager.approveCustomToolPermission(permKeys, persistent = true)
            }
        } else {
            val scope = deliveryScopeProvider?.invoke() ?: return
            scope.launch {
                try {
                    permissionManager.addTempScope("/tmp", read = true, write = true)
                    permissionManager.addPersistentScope("/workspace", read = true, write = true)
                    // 「始终允许」必须落成命令前缀规则，否则下次仍会询问。
                    // opaque 命令由 PermissionManager 判空、不写规则（下次仍人工确认）。
                    permissionManager.approveShellCommandAlways(command)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to persist always-allow rule")
                }
                // 规则持久化完成后再放行，避免 clearPendingPermission 触发重试时规则尚未落盘。
                resolvePermissionTurn(sessionId, agentId)
            }
            return
        }
        resolvePermissionTurn(sessionId, agentId)
    }

    fun denyPermissionOnce(sessionId: String, agentId: String) {
        resolvePermissionTurn(sessionId, agentId)
    }

    fun denyPermissionAlways(sessionId: String, agentId: String) {
        val command = _uiState.value.pendingPermissionCommand ?: return
        if (command.startsWith("CUSTOM_TOOL_PERM:")) {
            val permKeys = command.removePrefix("CUSTOM_TOOL_PERM:").split(",").map { it.trim() }
            val scope = deliveryScopeProvider?.invoke() ?: return
            scope.launch {
                permissionManager.denyCustomToolPermanently(permKeys)
            }
        } else {
            val commandPrefix = command.split(" ").firstOrNull() ?: command
            val scope = deliveryScopeProvider?.invoke() ?: return
            scope.launch {
                permissionManager.denyCustomToolPermanently(listOf("shell_$commandPrefix"))
            }
        }
        resolvePermissionTurn(sessionId, agentId)
    }

    fun respondToApproval(approved: Boolean, duration: com.lin.hippyagent.core.accessibility.ApprovalDuration = com.lin.hippyagent.core.accessibility.ApprovalDuration.ONCE) {
        actionApprover.respond(com.lin.hippyagent.core.accessibility.ApprovalResult(approved, duration))
    }

    fun clearMissingPermissions() {
        _uiState.update { it.copy(missingPermissions = emptyList()) }
    }

    fun updatePermissionState(pendingCommand: String?, missingPerms: List<String>) {
        if (pendingCommand != null) {
            _uiState.update {
                it.copy(
                    pendingPermissionCommand = pendingCommand,
                    pendingAlwaysAllowPrefix = alwaysAllowPrefixFor(pendingCommand)
                )
            }
        }
        if (missingPerms.isNotEmpty()) {
            _uiState.update { it.copy(missingPermissions = missingPerms) }
        }
    }

    /** 「始终允许」按钮旁展示的前缀规则；opaque 命令或自定义工具权限返回 null（不写规则）。 */
    private fun alwaysAllowPrefixFor(command: String): String? {
        if (command.startsWith("CUSTOM_TOOL_PERM:")) return null
        return ShellPermissionPlanner.deriveRules(command).firstOrNull()?.resourcePattern
    }

    private fun resolvePermissionTurn(sessionId: String, agentId: String) {
        _uiState.update { it.copy(pendingPermissionCommand = null, pendingAlwaysAllowPrefix = null) }
        onResolvePermissionTurns?.invoke()
        val scope = deliveryScopeProvider?.invoke() ?: return
        scope.launch {
            val agent = agentFactory.getAgent(agentId)
            agent?.clearPendingPermission(sessionId)
        }
    }
}
