package com.lin.hippyagent.core.privilege

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.FileInputStream

class ShizukuSystemApiBridge(
    private val context: Context
) : SystemApiBridge {

    @Volatile
    private var shizukuAlive = false

    init {
        Shizuku.addBinderReceivedListenerSticky { shizukuAlive = true }
        Shizuku.addBinderDeadListener { shizukuAlive = false }
    }

    override suspend fun availablePrivilege(): SystemApiBridge.PrivilegeLevel {
        if (shizukuAlive) {
            val granted = runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            if (granted) return SystemApiBridge.PrivilegeLevel.SHIZUKU
        }
        if (RootProbe.hasRoot()) {
            return SystemApiBridge.PrivilegeLevel.ROOT
        }
        return SystemApiBridge.PrivilegeLevel.NONE
    }

    override suspend fun execute(cmd: String, timeoutMs: Long): Result<String> = withContext(Dispatchers.IO) {
        when (availablePrivilege()) {
            SystemApiBridge.PrivilegeLevel.SHIZUKU -> executeViaShizuku(cmd, timeoutMs)
            SystemApiBridge.PrivilegeLevel.ROOT -> executeViaRoot(cmd, timeoutMs)
            SystemApiBridge.PrivilegeLevel.NONE -> Result.failure(IllegalStateException("No privilege available (Shizuku/Root 均不可用)"))
        }
    }

    private fun executeViaShizuku(cmd: String, timeoutMs: Long): Result<String> {
        return runCatching {
            val binder = Shizuku.getBinder()
                ?: throw IllegalStateException("Shizuku binder is null")
            val service = IShizukuService.Stub.asInterface(binder)
            val remoteProcess: IRemoteProcess = service.newProcess(
                arrayOf("sh", "-c", cmd), null, null
            )
            try {
                val stdoutPfd = remoteProcess.inputStream
                val stderrPfd = remoteProcess.errorStream
                val outcome = stdoutPfd.use { out ->
                    stderrPfd.use { err ->
                        runProcessWithTimeout(
                            stdout = FileInputStream(out.fileDescriptor),
                            stderr = FileInputStream(err.fileDescriptor),
                            timeoutMs = timeoutMs,
                            waitForExit = { remoteProcess.waitFor() },
                            terminate = { remoteProcess.destroy() }
                        )
                    }
                }
                if (outcome.timedOut) {
                    throw IllegalStateException("Shizuku execute timeout after ${timeoutMs}ms")
                }
                val exitCode = outcome.exitCode
                    ?: throw IllegalStateException("Shizuku execute failed: no exit code")
                if (exitCode == 0) outcome.stdout
                else throw IllegalStateException("exit=$exitCode stderr=${outcome.stderr}")
            } finally {
                runCatching { remoteProcess.destroy() }
            }
        }
    }

    private fun executeViaRoot(cmd: String, timeoutMs: Long): Result<String> {
        return runCatching {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            try {
                val outcome = runProcessWithTimeout(
                    stdout = process.inputStream,
                    stderr = process.errorStream,
                    timeoutMs = timeoutMs,
                    waitForExit = { process.waitFor() },
                    terminate = { process.destroyForcibly() }
                )
                if (outcome.timedOut) {
                    throw IllegalStateException("Root execute timeout after ${timeoutMs}ms")
                }
                val exitCode = outcome.exitCode
                    ?: throw IllegalStateException("Root execute failed: no exit code")
                if (exitCode == 0) outcome.stdout
                else throw IllegalStateException("exit=$exitCode stderr=${outcome.stderr}")
            } finally {
                runCatching { process.destroy() }
            }
        }
    }
}
