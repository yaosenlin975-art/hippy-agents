package com.lin.hippyagent.core.acp

import android.content.Context
import android.content.SharedPreferences

/** ACP 服务端配置持久化：启用状态与监听端口。 */
class AcpServerConfigStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("acp_server_config", Context.MODE_PRIVATE)

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getPort(): Int {
        val port = prefs.getInt(KEY_PORT, DEFAULT_PORT)
        return if (port in MIN_PORT..MAX_PORT) port else DEFAULT_PORT
    }

    fun setPort(port: Int) {
        prefs.edit().putInt(KEY_PORT, port).apply()
    }

    companion object {
        const val DEFAULT_PORT = 8090
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PORT = "port"
    }
}
