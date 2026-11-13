package com.lin.hippyagent.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lin.hippyagent.R
import com.lin.hippyagent.core.security.DEFAULT_APPROVAL_TIMEOUT_SEC
import com.lin.hippyagent.core.security.ToolSecuritySettingsStore
import com.lin.hippyagent.ui.components.HippyTopBar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolApprovalsScreen(
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // 配置经 ToolSecuritySettingsStore 落盘（DataStore），执行侧 AgentToolExecution/ToolApprovalManager 读取同一份
    val ctx = LocalContext.current
    val store = remember { ToolSecuritySettingsStore.getInstance(ctx) }
    val scope = rememberCoroutineScope()
    var requireApproval by remember { mutableStateOf(true) }
    var approvalTimeout by remember { mutableStateOf(DEFAULT_APPROVAL_TIMEOUT_SEC.toString()) }
    val pendingApprovals = remember { mutableStateListOf<String>() }

    LaunchedEffect(store) {
        val cfg = store.runtimeConfigFlow.first().approval
        requireApproval = cfg.requireApproval
        approvalTimeout = cfg.approvalTimeoutSec.toString()
    }

    Scaffold(
        topBar = {
            HippyTopBar(
                title = stringResource(R.string.tool_approval_title),
                showBackButton = true,
                onBackClick = onBackClick
            )
        }
    ) { padding ->
        Column(
            modifier = modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.tool_approval_title), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.tool_approval_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.tool_approval_required), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.tool_approval_required_desc), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = requireApproval, onCheckedChange = { v ->
                        requireApproval = v
                        scope.launch { store.setRequireApproval(v) }
                    })
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.tool_approval_timeout_seconds_label), style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = approvalTimeout,
                        onValueChange = { input ->
                            val digits = input.filter { it.isDigit() }.take(4)
                            approvalTimeout = digits
                            digits.toIntOrNull()?.let { sec -> scope.launch { store.setApprovalTimeoutSec(sec) } }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = requireApproval
                    )
                }
            }

            if (pendingApprovals.isNotEmpty()) {
                Text(stringResource(R.string.tool_approval_pending_label), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(pendingApprovals.toList(), key = { it }) { toolName ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(16.dp).fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(toolName, style = MaterialTheme.typography.bodyMedium)
                                    Text(stringResource(R.string.tool_approval_waiting), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { pendingApprovals.remove(toolName) }) {
                                    Text(stringResource(R.string.tool_approval_approve))
                                }
                                TextButton(onClick = { pendingApprovals.remove(toolName) }) {
                                    Text(stringResource(R.string.tool_approval_deny), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
