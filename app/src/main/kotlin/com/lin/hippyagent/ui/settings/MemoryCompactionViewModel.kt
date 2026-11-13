package com.lin.hippyagent.ui.settings

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lin.hippyagent.core.agent.AgentFactory
import com.lin.hippyagent.core.agent.config.RunningConfig
import com.lin.hippyagent.data.repository.AgentRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

@Immutable
data class MemoryCompactionUiState(
    val autoCompact: Boolean = true,
    val compactThresholdChars: String = "",
    val keepRecent: String = "",
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
)

/**
 * 记忆压缩页（ui/settings/MemoryCompactionScreen）配置落盘。
 *
 * 与执行侧共享同一配置：per-agent RunningConfig（agents/<agentId>.json）。
 * - autoCompact      → lightContextConfig.contextCompactConfig.enabled（执行侧：AgentLlmExecution / ContextManager）
 * - compactThreshold → contextCompactConfig.compactThresholdRatio（执行侧阈值 = maxInputLength * ratio，单位 token；
 *                      页面单位为字符数，按 tokenCountEstimateDivisor 折算）
 * - keepRecent       → lightContextConfig.toolResultPruningConfig.pruningRecentN
 *
 * 保存后 agentFactory.reloadAgent 使运行中的 Agent 读取新值（与 RunningConfigViewModel 同一口径）。
 */
class MemoryCompactionViewModel(
    private val repository: AgentRepository,
    private val agentId: String,
    private val agentFactory: AgentFactory,
    private val application: Application
) : ViewModel() {

    private val _uiState = MutableStateFlow(MemoryCompactionUiState())
    val uiState: StateFlow<MemoryCompactionUiState> = _uiState.asStateFlow()

    private var persistJob: Job? = null

    init {
        loadConfig()
    }

    fun loadConfig() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val config = repository.getRunningConfig(agentId).first()
                _uiState.update {
                    it.copy(
                        autoCompact = config.lightContextConfig.contextCompactConfig.enabled,
                        compactThresholdChars = compactionThresholdChars(config).toString(),
                        keepRecent = config.lightContextConfig.toolResultPruningConfig.pruningRecentN.toString(),
                        isLoading = false,
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to load memory compaction config")
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun setAutoCompact(value: Boolean) {
        _uiState.update { it.copy(autoCompact = value) }
        persist()
    }

    fun setCompactThreshold(value: String) {
        _uiState.update { it.copy(compactThresholdChars = value.filter { c -> c.isDigit() }.take(9)) }
        persist()
    }

    fun setKeepRecent(value: String) {
        _uiState.update { it.copy(keepRecent = value.filter { c -> c.isDigit() }.take(6)) }
        persist()
    }

    private fun persist() {
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            delay(400) // 文本输入去抖
            try {
                val s = _uiState.value
                val current = repository.getRunningConfig(agentId).first()
                val updated = withMemoryCompactionSettings(
                    config = current,
                    autoCompact = s.autoCompact,
                    thresholdChars = s.compactThresholdChars.toLongOrNull(),
                    keepRecent = s.keepRecent.toIntOrNull(),
                )
                repository.saveRunningConfig(agentId, updated)
                    .onSuccess {
                        _uiState.update { it.copy(isSaving = false) }
                        agentFactory.reloadAgent(agentId)
                    }
                    .onFailure { e ->
                        Timber.e(e, "Failed to save memory compaction config")
                        _uiState.update { it.copy(isSaving = false) }
                    }
            } catch (e: Exception) {
                Timber.e(e, "Failed to save memory compaction config")
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }
}

/**
 * 执行侧压缩预算（token）折算为页面展示的字符数：
 * chars = compactThresholdRatio * maxInputLength * tokenCountEstimateDivisor
 */
fun compactionThresholdChars(config: RunningConfig): Int {
    val light = config.lightContextConfig
    return (light.contextCompactConfig.compactThresholdRatio * config.maxInputLength * light.tokenCountEstimateDivisor).toInt()
}

/**
 * 把页面三项写回 RunningConfig；非法输入（null/<=0）保留对应旧值。
 * ratio = chars / (maxInputLength * tokenCountEstimateDivisor)，钳制到 [0.05, 1.0]。
 */
fun withMemoryCompactionSettings(
    config: RunningConfig,
    autoCompact: Boolean,
    thresholdChars: Long?,
    keepRecent: Int?
): RunningConfig {
    val light = config.lightContextConfig
    val compact = light.contextCompactConfig
    val pruning = light.toolResultPruningConfig
    val denominator = config.maxInputLength.toLong() * light.tokenCountEstimateDivisor.toLong()
    val ratio = if (thresholdChars != null && thresholdChars > 0 && denominator > 0) {
        (thresholdChars.toFloat() / denominator).coerceIn(0.05f, 1.0f)
    } else {
        compact.compactThresholdRatio
    }
    return config.copy(
        lightContextConfig = light.copy(
            contextCompactConfig = compact.copy(enabled = autoCompact, compactThresholdRatio = ratio),
            toolResultPruningConfig = if (keepRecent != null && keepRecent > 0) {
                pruning.copy(pruningRecentN = keepRecent)
            } else {
                pruning
            },
        )
    )
}
