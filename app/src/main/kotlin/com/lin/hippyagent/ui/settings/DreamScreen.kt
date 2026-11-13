package com.lin.hippyagent.ui.settings

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lin.hippyagent.R
import com.lin.hippyagent.core.agent.session.AppDatabase
import com.lin.hippyagent.core.agent.session.DreamHistoryEntity
import com.lin.hippyagent.core.memory.DreamMemoryManager
import com.lin.hippyagent.core.memory.DreamScheduler
import com.lin.hippyagent.core.memory.DreamSettings
import com.lin.hippyagent.core.memory.DreamSettingsStore
import com.lin.hippyagent.core.skill.curator.CuratorEngine
import com.lin.hippyagent.core.skill.curator.CuratorSkillManifest
import com.lin.hippyagent.ui.components.HippyTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** DreamScreen 配置区 UI 状态；间隔/保留天数为文本框输入，非法输入保留旧落盘值 */
data class DreamSettingsUiState(
    val dreamEnabled: Boolean = true,
    val dreamIntervalHours: String = "24",
    val dreamOnCharge: Boolean = true,
    val dreamOnWifi: Boolean = true,
    val dreamOnIdle: Boolean = true,
    val retentionDays: String = "30",
)

class DreamViewModel(
    private val dreamManager: DreamMemoryManager,
    private val database: AppDatabase,
    private val settingsStore: DreamSettingsStore,
    private val application: Application
) : ViewModel() {
    private val _history = MutableStateFlow<List<DreamHistoryEntity>>(emptyList())
    val history: StateFlow<List<DreamHistoryEntity>> = _history

    private val _triggering = MutableStateFlow(false)
    val triggering: StateFlow<Boolean> = _triggering

    private val _curatorSkills = MutableStateFlow<List<CuratorSkillManifest>>(emptyList())
    val curatorSkills: StateFlow<List<CuratorSkillManifest>> = _curatorSkills

    private val _curatorStats = MutableStateFlow<Triple<Int, Int, Int>>(Triple(0, 0, 0))
    val curatorStats: StateFlow<Triple<Int, Int, Int>> = _curatorStats

    private val _settings = MutableStateFlow(DreamSettingsUiState())
    val settings: StateFlow<DreamSettingsUiState> = _settings

    private var settingsPersistJob: Job? = null

    init {
        loadHistory()
        loadSettings()
    }

    fun loadHistory() {
        viewModelScope.launch {
            _history.value = database.dreamHistoryDao().getRecent(20)
        }
    }

    fun loadCuratorData(curatorEngine: CuratorEngine) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                _curatorSkills.value = curatorEngine.getAutoSkills()
                _curatorStats.value = curatorEngine.getAutoSkillStats()
            }
        }
    }

    fun triggerNow() {
        viewModelScope.launch {
            _triggering.value = true
            dreamManager.triggerDream()
            loadHistory()
            _triggering.value = false
        }
    }

    private fun loadSettings() {
        viewModelScope.launch {
            val s = runCatching { settingsStore.settingsFlow.first() }.getOrNull() ?: return@launch
            _settings.value = DreamSettingsUiState(
                dreamEnabled = s.dreamEnabled,
                dreamIntervalHours = s.dreamIntervalHours.toString(),
                dreamOnCharge = s.dreamOnCharge,
                dreamOnWifi = s.dreamOnWifi,
                dreamOnIdle = s.dreamOnIdle,
                retentionDays = s.retentionDays.toString()
            )
        }
    }

    fun setDreamEnabled(value: Boolean) {
        _settings.update { it.copy(dreamEnabled = value) }
        persistSettings()
    }

    fun setDreamIntervalHours(value: String) {
        _settings.update { it.copy(dreamIntervalHours = value.filter { c -> c.isDigit() }.take(4)) }
        persistSettings()
    }

    fun setDreamOnCharge(value: Boolean) {
        _settings.update { it.copy(dreamOnCharge = value) }
        persistSettings()
    }

    fun setDreamOnWifi(value: Boolean) {
        _settings.update { it.copy(dreamOnWifi = value) }
        persistSettings()
    }

    fun setDreamOnIdle(value: Boolean) {
        _settings.update { it.copy(dreamOnIdle = value) }
        persistSettings()
    }

    fun setRetentionDays(value: String) {
        _settings.update { it.copy(retentionDays = value.filter { c -> c.isDigit() }.take(4)) }
        persistSettings()
    }

    /** 落盘后重放调度：DreamScheduler 按 DreamSettingsStore 当前值重排/取消周期任务 */
    private fun persistSettings() {
        settingsPersistJob?.cancel()
        settingsPersistJob = viewModelScope.launch {
            delay(400) // 文本输入去抖
            val s = _settings.value
            runCatching {
                settingsStore.update(
                    dreamEnabled = s.dreamEnabled,
                    intervalHours = s.dreamIntervalHours.toIntOrNull(),
                    onCharge = s.dreamOnCharge,
                    onWifi = s.dreamOnWifi,
                    onIdle = s.dreamOnIdle,
                    retentionDays = s.retentionDays.toIntOrNull()
                )
                DreamScheduler.schedule(application)
            }.onFailure { e ->
                Timber.e(e, "Failed to persist dream settings")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DreamScreen(
    onBackClick: () -> Unit,
    viewModel: DreamViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val history by viewModel.history.collectAsStateWithLifecycle()
    val triggering by viewModel.triggering.collectAsStateWithLifecycle()
    val curatorSkills by viewModel.curatorSkills.collectAsStateWithLifecycle()
    val curatorStats by viewModel.curatorStats.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val curatorEngine = org.koin.compose.koinInject<CuratorEngine>()

    LaunchedEffect(curatorEngine) {
        viewModel.loadCuratorData(curatorEngine)
    }

    Scaffold(
        topBar = {
            HippyTopBar(
                title = stringResource(R.string.dream_title),
                showBackButton = true,
                onBackClick = onBackClick
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.dream_title), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.dream_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(16.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.dream_enable), style = MaterialTheme.typography.bodyMedium)
                            Text(stringResource(R.string.dream_enable_desc), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = settings.dreamEnabled,
                            onCheckedChange = { enabled ->
                                viewModel.setDreamEnabled(enabled)
                            }
                        )
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.dream_interval_hours), style = MaterialTheme.typography.bodyMedium)
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = settings.dreamIntervalHours,
                            onValueChange = { viewModel.setDreamIntervalHours(it) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            enabled = settings.dreamEnabled
                        )
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.dream_charge_only), style = MaterialTheme.typography.bodyMedium)
                            }
                            Switch(checked = settings.dreamOnCharge, onCheckedChange = { viewModel.setDreamOnCharge(it) }, enabled = settings.dreamEnabled)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.dream_wifi_required), style = MaterialTheme.typography.bodyMedium)
                            }
                            Switch(checked = settings.dreamOnWifi, onCheckedChange = { viewModel.setDreamOnWifi(it) }, enabled = settings.dreamEnabled)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.dream_idle_only), style = MaterialTheme.typography.bodyMedium)
                            }
                            Switch(checked = settings.dreamOnIdle, onCheckedChange = { viewModel.setDreamOnIdle(it) }, enabled = settings.dreamEnabled)
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.dream_retention_days), style = MaterialTheme.typography.bodyMedium)
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = settings.retentionDays,
                            onValueChange = { viewModel.setRetentionDays(it) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            enabled = settings.dreamEnabled
                        )
                    }
                }
            }

            item {
                Button(
                    onClick = { viewModel.triggerNow() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !triggering
                ) {
                    if (triggering) {
                        CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp))
                    }
                    Text(if (triggering) stringResource(R.string.dream_executing) else stringResource(R.string.dream_trigger_now))
                }
            }

            if (history.isNotEmpty()) {
                item {
                    Text(stringResource(R.string.dream_history), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                }
                items(history, key = { it.triggeredAt }) { entry ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    formatTimestamp(entry.triggeredAt),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    entry.status,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (entry.status == "completed") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }
                            entry.message?.let {
                                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            entry.elapsedMs?.let { ms ->
                                Text(stringResource(R.string.dream_elapsed_ms, ms), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(8.dp))
                Text(stringResource(R.string.dream_curator_title), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.dream_auto_skill_mgmt), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.dream_curator_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            StatItem(stringResource(R.string.dream_stat_extracted), curatorStats.first.toString())
                            StatItem(stringResource(R.string.dream_stat_active), curatorStats.second.toString())
                            StatItem(stringResource(R.string.dream_stat_archived), curatorStats.third.toString())
                        }
                    }
                }
            }

            if (curatorSkills.isNotEmpty()) {
                items(curatorSkills, key = { it.id }) { skill ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    skill.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    stringResource(R.string.dream_skill_usage_count, skill.usageCount),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (skill.description.isNotBlank()) {
                                Text(
                                    skill.description,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2
                                )
                            }
                            if (skill.confidence > 0f) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(stringResource(R.string.memory_confidence), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                                    LinearProgressIndicator(
                                        progress = { skill.confidence },
                                        modifier = Modifier.weight(1f).height(4.dp),
                                    )
                                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                                    Text(
                                        "${(skill.confidence * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.dream_no_auto_skills),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(80.dp)) }
        }
    }
}

@Composable
private fun StatItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun formatTimestamp(ts: Long): String {
    val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    return sdf.format(Date(ts))
}
