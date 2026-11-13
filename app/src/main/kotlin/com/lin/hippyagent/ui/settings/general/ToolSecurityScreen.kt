package com.lin.hippyagent.ui.settings.general

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lin.hippyagent.R
import com.lin.hippyagent.core.security.TOOL_POLICY_ALLOW_ALL
import com.lin.hippyagent.core.security.TOOL_POLICY_DENY_ALL
import com.lin.hippyagent.core.security.TOOL_POLICY_REQUIRE_APPROVAL
import com.lin.hippyagent.core.security.ToolSecuritySettingsStore
import com.lin.hippyagent.ui.components.HippyTopBar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolSecurityScreen(onBackClick: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    // 配置经 ToolSecuritySettingsStore 落盘（DataStore），执行侧 AgentToolExecution 策略闸门读取同一份
    val store = remember { ToolSecuritySettingsStore.getInstance(ctx) }
    val scope = rememberCoroutineScope()
    var policy by remember { mutableIntStateOf(TOOL_POLICY_REQUIRE_APPROVAL) }
    var fileAccess by remember { mutableStateOf(true) }
    var networkAccess by remember { mutableStateOf(true) }
    var shellAccess by remember { mutableStateOf(false) }
    var smsAccess by remember { mutableStateOf(false) }

    LaunchedEffect(store) {
        val s = store.runtimeConfigFlow.first().security
        policy = s.policy
        fileAccess = s.fileAccess
        networkAccess = s.networkAccess
        shellAccess = s.shellAccess
        smsAccess = s.smsAccess
    }
    Scaffold(topBar = { HippyTopBar(title = stringResource(R.string.tool_security_policy), showBackButton = true, onBackClick = onBackClick) }) { padding ->
        LazyColumn(modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp)) {
            item { Spacer(Modifier.height(8.dp)); Text(stringResource(R.string.tool_security_execution_policy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(16.dp)) {
                        listOf(TOOL_POLICY_ALLOW_ALL to stringResource(R.string.tool_security_allow_all), TOOL_POLICY_REQUIRE_APPROVAL to stringResource(R.string.tool_security_require_approval), TOOL_POLICY_DENY_ALL to stringResource(R.string.tool_security_deny_all)).forEach { (v, label) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = policy == v, onClick = {
                                    policy = v
                                    scope.launch { store.setPolicy(v) }
                                }, colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary))
                                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                        if (policy == 1) Text(stringResource(R.string.tool_security_manual_confirm), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 36.dp, top = 4.dp))
                    }
                }
            }
            item { Text(stringResource(R.string.tool_security_permission_control), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column {
                        SecRow(stringResource(R.string.tool_security_file_access), stringResource(R.string.tool_security_file_access_desc), fileAccess) { v ->
                            fileAccess = v
                            scope.launch { store.setFileAccess(v) }
                        }
                        SecRow(stringResource(R.string.tool_security_network_access), stringResource(R.string.tool_security_network_access_desc), networkAccess) { v ->
                            networkAccess = v
                            scope.launch { store.setNetworkAccess(v) }
                        }
                        SecRow(stringResource(R.string.tool_security_shell_access), stringResource(R.string.tool_security_shell_access_desc), shellAccess) { v ->
                            shellAccess = v
                            scope.launch { store.setShellAccess(v) }
                        }
                        SecRow(stringResource(R.string.tool_security_sms_access), stringResource(R.string.tool_security_sms_access_desc), smsAccess) { v ->
                            smsAccess = v
                            scope.launch { store.setSmsAccess(v) }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

@Composable
private fun SecRow(title: String, desc: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyMedium); Text(desc, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(checked = checked, onCheckedChange = onToggle, colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary))
    }
}
