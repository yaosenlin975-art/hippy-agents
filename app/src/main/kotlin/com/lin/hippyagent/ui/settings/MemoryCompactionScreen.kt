package com.lin.hippyagent.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lin.hippyagent.R
import com.lin.hippyagent.ui.components.HippyTopBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryCompactionScreen(
    viewModel: MemoryCompactionViewModel,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // 配置经 MemoryCompactionViewModel 落盘到 per-agent RunningConfig，执行侧 AgentLlmExecution/ContextManager 读取同一份
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val autoCompact = uiState.autoCompact
    val compactThreshold = uiState.compactThresholdChars
    val keepRecent = uiState.keepRecent

    Scaffold(
        topBar = {
            HippyTopBar(
                title = stringResource(R.string.memory_compaction),
                showBackButton = true,
                onBackClick = onBackClick
            )
        }
    ) { padding ->
        Column(
            modifier = modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 说明
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.memory_compaction), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.memory_compaction_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 自动压缩开关
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.memory_auto_compact), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.memory_auto_compact_desc), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = autoCompact, onCheckedChange = { viewModel.setAutoCompact(it) })
                }
            }

            // 压缩阈值
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.memory_compact_threshold), style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = compactThreshold,
                        onValueChange = { viewModel.setCompactThreshold(it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = autoCompact
                    )
                }
            }

            // 保留最近记忆
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.memory_keep_recent), style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = keepRecent,
                        onValueChange = { viewModel.setKeepRecent(it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = autoCompact
                    )
                }
            }
        }
    }
}

