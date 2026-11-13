package com.lin.hippyagent.ui.settings.acp

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import com.lin.hippyagent.R
import com.lin.hippyagent.core.acp.AcpServer
import com.lin.hippyagent.core.acp.AcpServerConfigStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Immutable
data class ACPUiState(
    val enabled: Boolean = false,
    val port: Int = AcpServerConfigStore.DEFAULT_PORT,
    val boundPort: Int = 0,
    val running: Boolean = false,
    val error: String? = null,
    val showPortDialog: Boolean = false
)

class ACPViewModel(
    private val server: AcpServer,
    private val configStore: AcpServerConfigStore,
    private val application: Application
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ACPUiState(
            enabled = configStore.isEnabled(),
            port = configStore.getPort()
        )
    )
    val uiState: StateFlow<ACPUiState> = _uiState.asStateFlow()

    init {
        refreshStatus()
        if (configStore.isEnabled()) startServer()
    }

    /** 运行状态来自真实监听端口 + TCP 探测，不使用本地布尔。 */
    fun refreshStatus() {
        val running = server.isRunning && server.probe()
        _uiState.update {
            it.copy(
                enabled = configStore.isEnabled(),
                running = running,
                boundPort = if (running) server.boundPort else 0
            )
        }
    }

    fun setEnabled(enabled: Boolean) {
        configStore.setEnabled(enabled)
        _uiState.update { it.copy(enabled = enabled, error = null) }
        if (enabled) startServer() else stopServer()
    }

    fun toggleServer() {
        setEnabled(!_uiState.value.running)
    }

    fun showPortDialog() {
        _uiState.update { it.copy(showPortDialog = true) }
    }

    fun dismissPortDialog() {
        _uiState.update { it.copy(showPortDialog = false) }
    }

    /** 端口落盘；运行中则立即在新端口重启，使改动真实生效。 */
    fun applyPort(port: Int): Boolean {
        if (port !in AcpServerConfigStore.MIN_PORT..AcpServerConfigStore.MAX_PORT) return false
        configStore.setPort(port)
        _uiState.update { it.copy(port = port, showPortDialog = false, error = null) }
        if (server.isRunning) {
            server.stop()
            startServer()
        }
        return true
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun startServer() {
        server.start(_uiState.value.port).onFailure { e ->
            configStore.setEnabled(false)
            _uiState.update {
                it.copy(
                    enabled = false,
                    error = application.getString(R.string.acp_start_failed, e.message ?: "")
                )
            }
        }
        refreshStatus()
    }

    private fun stopServer() {
        server.stop()
        refreshStatus()
    }
}
