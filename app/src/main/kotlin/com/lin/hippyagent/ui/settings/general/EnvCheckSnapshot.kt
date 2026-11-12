package com.lin.hippyagent.ui.settings.general

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

@Immutable
internal data class EnvCheckSnapshot(
    val states: List<EnvCheckState>,
    val lastCheckedAt: Long? = null
)

internal fun shouldAutoCheck(snapshot: EnvCheckSnapshot): Boolean = snapshot.states.isEmpty()

internal fun saveEnvCheckSnapshot(snapshot: EnvCheckSnapshot): List<Any> = buildList {
    add(snapshot.lastCheckedAt ?: NO_LAST_CHECKED_AT)
    add(snapshot.states.size)
    snapshot.states.forEach { state ->
        add(state.name)
        add(
            when (state.isInstalled) {
                null -> UNKNOWN_INSTALL_STATUS
                false -> NOT_INSTALLED_STATUS
                true -> INSTALLED_STATUS
            }
        )
        add(state.version)
        add(state.installOutput)
    }
}

internal fun restoreEnvCheckSnapshot(values: List<Any>): EnvCheckSnapshot? {
    if (values.size < 2) return null
    val savedTimestamp = values[0] as? Long ?: return null
    val lastCheckedAt = savedTimestamp.takeUnless { it == NO_LAST_CHECKED_AT }
    val count = values[1] as? Int ?: return null
    if (count < 0 || values.size != 2 + count * SAVED_STATE_FIELD_COUNT) return null

    val states = ArrayList<EnvCheckState>(count)
    repeat(count) { index ->
        val offset = 2 + index * SAVED_STATE_FIELD_COUNT
        val name = values[offset] as? String ?: return null
        val isInstalled = when (values[offset + 1] as? Int) {
            UNKNOWN_INSTALL_STATUS -> null
            NOT_INSTALLED_STATUS -> false
            INSTALLED_STATUS -> true
            else -> return null
        }
        val version = values[offset + 2] as? String ?: return null
        val installOutput = values[offset + 3] as? String ?: return null
        states += EnvCheckState(
            name = name,
            isInstalled = isInstalled,
            version = version,
            installOutput = installOutput
        )
    }
    return EnvCheckSnapshot(states, lastCheckedAt)
}

internal val EnvCheckSnapshotSaver: Saver<EnvCheckSnapshot, Any> = listSaver(
    save = { snapshot -> saveEnvCheckSnapshot(snapshot) },
    restore = ::restoreEnvCheckSnapshot
)

private const val NO_LAST_CHECKED_AT = -1L
private const val UNKNOWN_INSTALL_STATUS = -1
private const val NOT_INSTALLED_STATUS = 0
private const val INSTALLED_STATUS = 1
private const val SAVED_STATE_FIELD_COUNT = 4
