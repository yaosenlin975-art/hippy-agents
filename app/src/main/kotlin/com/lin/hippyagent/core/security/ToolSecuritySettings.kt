package com.lin.hippyagent.core.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.toolSecurityDataStore: DataStore<Preferences> by preferencesDataStore(name = "tool_security_settings")

/** 工具执行策略取值：全部允许 / 需要审批 / 全部拒绝（对应 ui/settings/general/ToolSecurityScreen 单选项） */
const val TOOL_POLICY_ALLOW_ALL = 0
const val TOOL_POLICY_REQUIRE_APPROVAL = 1
const val TOOL_POLICY_DENY_ALL = 2

/** 默认审批超时（秒），与 ToolApprovalManager 旧硬编码值一致 */
const val DEFAULT_APPROVAL_TIMEOUT_SEC = 300

/** ToolSecurityScreen 落盘的执行策略 + 分类访问开关 */
data class ToolSecuritySettings(
    val policy: Int = TOOL_POLICY_REQUIRE_APPROVAL,
    val fileAccess: Boolean = true,
    val networkAccess: Boolean = true,
    val shellAccess: Boolean = false,
    val smsAccess: Boolean = false,
)

/** ToolApprovalsScreen 落盘的审批开关 + 超时 */
data class ToolApprovalSettings(
    val requireApproval: Boolean = true,
    val approvalTimeoutSec: Int = DEFAULT_APPROVAL_TIMEOUT_SEC,
)

/** 一次工具调用执行前读取的运行时配置快照 */
data class ToolGuardRuntimeConfig(
    val security: ToolSecuritySettings = ToolSecuritySettings(),
    val approval: ToolApprovalSettings = ToolApprovalSettings(),
)

/** 工具按名称归类到访问开关（FILE/NETWORK/SHELL/SMS），未归类工具不受限 */
enum class ToolAccessCategory {
    FILE, NETWORK, SHELL, SMS;

    val displayName: String
        get() = when (this) {
            FILE -> "文件"
            NETWORK -> "网络"
            SHELL -> "Shell"
            SMS -> "短信"
        }

    companion object {
        private val exactNames: Map<ToolAccessCategory, Set<String>> = mapOf(
            FILE to setOf(
                "read_file", "write_file", "append_file", "delete_file", "edit_file",
                "get_file_size", "get_text_lines_count", "list_directory", "glob_search", "grep_search",
                "read_docx", "read_pdf", "read_pptx", "read_xlsx", "skill_read_file",
                "send_file_to_user", "get_working_directory",
            ),
            NETWORK to setOf("web_fetch", "web_search", "browser", "himalaya_email", "image_generate"),
            SHELL to setOf("execute_shell", "gradle_build", "gradle_clean", "gradle_tasks", "gradle_test"),
            SMS to setOf("sms_list", "sms_send"),
        )

        private val prefixes: List<Pair<ToolAccessCategory, List<String>>> = listOf(
            SHELL to listOf("gradle_", "execute_", "run_"),
            SMS to listOf("sms_"),
            NETWORK to listOf("web_"),
        )

        fun fromToolName(name: String): ToolAccessCategory? {
            val n = name.lowercase().trim()
            for (category in entries) {
                if (n in (exactNames[category] ?: emptySet())) return category
            }
            for ((category, ps) in prefixes) {
                if (ps.any { n.startsWith(it) }) return category
            }
            return null
        }
    }
}

/**
 * 分类访问开关判定：返回命中的被禁分类，未禁用/未归类返回 null。
 * 全部拒绝（policy=DENY_ALL）在调用方单独短路，不走本函数。
 */
fun ToolSecuritySettings.blockingCategory(toolName: String): ToolAccessCategory? {
    val category = ToolAccessCategory.fromToolName(toolName) ?: return null
    val allowed = when (category) {
        ToolAccessCategory.FILE -> fileAccess
        ToolAccessCategory.NETWORK -> networkAccess
        ToolAccessCategory.SHELL -> shellAccess
        ToolAccessCategory.SMS -> smsAccess
    }
    return if (allowed) null else category
}

/** 高风险工具是否需要走审批：审批开关开 且 策略为「需要审批」 */
fun ToolApprovalSettings.approvalRequired(policy: Int): Boolean =
    requireApproval && policy == TOOL_POLICY_REQUIRE_APPROVAL

/**
 * 工具安全/审批设置持久化（DataStore，对齐 ToolGuardSettings 模式）。
 * 写入方：ui/settings/ToolApprovalsScreen、ui/settings/general/ToolSecurityScreen。
 * 读取方：core/agent/AgentToolExecution（执行前闸门）、ToolApprovalManager（审批超时）。
 */
class ToolSecuritySettingsStore(private val context: Context) {

    private val dataStore = context.toolSecurityDataStore

    val runtimeConfigFlow: Flow<ToolGuardRuntimeConfig> = dataStore.data.map { prefs ->
        ToolGuardRuntimeConfig(
            security = ToolSecuritySettings(
                policy = prefs[KEY_POLICY] ?: TOOL_POLICY_REQUIRE_APPROVAL,
                fileAccess = prefs[KEY_FILE_ACCESS] ?: true,
                networkAccess = prefs[KEY_NETWORK_ACCESS] ?: true,
                shellAccess = prefs[KEY_SHELL_ACCESS] ?: false,
                smsAccess = prefs[KEY_SMS_ACCESS] ?: false,
            ),
            approval = ToolApprovalSettings(
                requireApproval = prefs[KEY_REQUIRE_APPROVAL] ?: true,
                approvalTimeoutSec = prefs[KEY_APPROVAL_TIMEOUT] ?: DEFAULT_APPROVAL_TIMEOUT_SEC,
            ),
        )
    }

    suspend fun setPolicy(value: Int) = dataStore.edit { it[KEY_POLICY] = value }

    suspend fun setFileAccess(value: Boolean) = dataStore.edit { it[KEY_FILE_ACCESS] = value }

    suspend fun setNetworkAccess(value: Boolean) = dataStore.edit { it[KEY_NETWORK_ACCESS] = value }

    suspend fun setShellAccess(value: Boolean) = dataStore.edit { it[KEY_SHELL_ACCESS] = value }

    suspend fun setSmsAccess(value: Boolean) = dataStore.edit { it[KEY_SMS_ACCESS] = value }

    suspend fun setRequireApproval(value: Boolean) = dataStore.edit { it[KEY_REQUIRE_APPROVAL] = value }

    suspend fun setApprovalTimeoutSec(value: Int) =
        dataStore.edit { it[KEY_APPROVAL_TIMEOUT] = value.coerceIn(5, 3600) }

    companion object {
        @Volatile
        private var instance: ToolSecuritySettingsStore? = null

        fun getInstance(context: Context): ToolSecuritySettingsStore {
            return instance ?: synchronized(this) {
                instance ?: ToolSecuritySettingsStore(context.applicationContext).also { instance = it }
            }
        }

        private val KEY_POLICY = intPreferencesKey("tool_policy")
        private val KEY_FILE_ACCESS = booleanPreferencesKey("file_access")
        private val KEY_NETWORK_ACCESS = booleanPreferencesKey("network_access")
        private val KEY_SHELL_ACCESS = booleanPreferencesKey("shell_access")
        private val KEY_SMS_ACCESS = booleanPreferencesKey("sms_access")
        private val KEY_REQUIRE_APPROVAL = booleanPreferencesKey("require_approval")
        private val KEY_APPROVAL_TIMEOUT = intPreferencesKey("approval_timeout_sec")
    }
}
