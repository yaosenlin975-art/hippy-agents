package com.lin.hippyagent.core.memory

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dreamSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "dream_settings")

/** 默认值与旧硬编码行为一致：调度默认 DreamConfig()（Deep 24h）、日常记忆清理默认 30 天 */
const val DEFAULT_DREAM_INTERVAL_HOURS = 24
const val DEFAULT_DREAM_RETENTION_DAYS = 30

/** DreamScreen 六项配置的落盘形态 */
data class DreamSettings(
    val dreamEnabled: Boolean = true,
    val dreamIntervalHours: Int = DEFAULT_DREAM_INTERVAL_HOURS,
    val dreamOnCharge: Boolean = true,
    val dreamOnWifi: Boolean = true,
    val dreamOnIdle: Boolean = true,
    val retentionDays: Int = DEFAULT_DREAM_RETENTION_DAYS,
)

/**
 * 六项落盘配置映射为三阶段调度配置（纯函数，JVM 可测）：
 * - dreamEnabled=false → 三阶段全部取消调度
 * - dreamIntervalHours 套用 Deep 主阶段（triggerDream 即 Deep；UI 默认 24 与 Deep 默认 24 一致），
 *   Light（6h 去重）/REM（168h + 01:00-05:00 窗口）保持各自既定节奏
 * - dreamOnCharge / dreamOnWifi / dreamOnIdle → WorkManager 约束
 *   （Light 仅空闲，Deep/REM 充电+WiFi+空闲，与原硬编码默认一致）
 */
fun DreamSettings.toDreamConfig(): DreamConfig = DreamConfig(
    light = LightDreamConfig(enabled = dreamEnabled),
    deep = DeepDreamConfig(enabled = dreamEnabled, intervalHours = dreamIntervalHours),
    rem = RemDreamConfig(enabled = dreamEnabled),
    execution = DreamExecutionConfig(
        requireCharging = dreamOnCharge,
        requireWifi = dreamOnWifi,
        requireIdle = dreamOnIdle,
    ),
)

/**
 * Dream 配置持久化（DataStore，对齐 ToolSecuritySettingsStore 模式）。
 * 写入方：ui/settings/DreamScreen（DreamViewModel）。
 * 读取方：DreamScheduler.schedule（启用开关/间隔/约束）、DreamMemoryManager（保留天数）。
 */
class DreamSettingsStore(private val context: Context) {

    private val dataStore = context.dreamSettingsDataStore

    val settingsFlow: Flow<DreamSettings> = dataStore.data.map { prefs ->
        DreamSettings(
            dreamEnabled = prefs[KEY_ENABLED] ?: true,
            dreamIntervalHours = prefs[KEY_INTERVAL_HOURS] ?: DEFAULT_DREAM_INTERVAL_HOURS,
            dreamOnCharge = prefs[KEY_ON_CHARGE] ?: true,
            dreamOnWifi = prefs[KEY_ON_WIFI] ?: true,
            dreamOnIdle = prefs[KEY_ON_IDLE] ?: true,
            retentionDays = prefs[KEY_RETENTION_DAYS] ?: DEFAULT_DREAM_RETENTION_DAYS,
        )
    }

    /** 整体写入；intervalHours / retentionDays 为 null 时保留旧值（对应文本框非法输入） */
    suspend fun update(
        dreamEnabled: Boolean,
        intervalHours: Int?,
        onCharge: Boolean,
        onWifi: Boolean,
        onIdle: Boolean,
        retentionDays: Int?
    ) = dataStore.edit {
        it[KEY_ENABLED] = dreamEnabled
        intervalHours?.let { v -> it[KEY_INTERVAL_HOURS] = v.coerceIn(1, 8760) }
        it[KEY_ON_CHARGE] = onCharge
        it[KEY_ON_WIFI] = onWifi
        it[KEY_ON_IDLE] = onIdle
        retentionDays?.let { v -> it[KEY_RETENTION_DAYS] = v.coerceIn(1, 365) }
    }

    companion object {
        @Volatile
        private var instance: DreamSettingsStore? = null

        fun getInstance(context: Context): DreamSettingsStore {
            return instance ?: synchronized(this) {
                instance ?: DreamSettingsStore(context.applicationContext).also { instance = it }
            }
        }

        private val KEY_ENABLED = booleanPreferencesKey("dream_enabled")
        private val KEY_INTERVAL_HOURS = intPreferencesKey("dream_interval_hours")
        private val KEY_ON_CHARGE = booleanPreferencesKey("dream_on_charge")
        private val KEY_ON_WIFI = booleanPreferencesKey("dream_on_wifi")
        private val KEY_ON_IDLE = booleanPreferencesKey("dream_on_idle")
        private val KEY_RETENTION_DAYS = intPreferencesKey("dream_retention_days")
    }
}
