package com.lin.hippyagent.ui.settings.general

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnvCheckSnapshotTest {
    @Test
    fun `automatic check runs only when no prior check is saved`() {
        val savedStates = listOf(EnvCheckState(name = "Node.js", isInstalled = true, version = "v22.1.0"))
        assertTrue(shouldAutoCheck(EnvCheckSnapshot(states = emptyList())))
        assertFalse(
            shouldAutoCheck(
                EnvCheckSnapshot(
                    states = savedStates,
                    lastCheckedAt = 1_700_000_000_000L
                )
            )
        )
        assertFalse(shouldAutoCheck(EnvCheckSnapshot(states = savedStates)))
    }

    @Test
    fun `snapshot saver restores statuses and last checked time`() {
        val snapshot = EnvCheckSnapshot(
            states = listOf(
                EnvCheckState(
                    name = "Node.js",
                    isInstalled = true,
                    version = "v22.1.0",
                    installOutput = "Installed"
                ),
                EnvCheckState(name = "Python", isInstalled = false, version = "not found")
            ),
            lastCheckedAt = 1_700_000_000_000L
        )

        val restored = restoreEnvCheckSnapshot(saveEnvCheckSnapshot(snapshot))

        assertEquals(snapshot, restored)
    }
}
