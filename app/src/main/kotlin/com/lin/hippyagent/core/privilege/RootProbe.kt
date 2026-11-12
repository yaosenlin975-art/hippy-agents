package com.lin.hippyagent.core.privilege

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicReference

/**
 * Root 探测器。5 秒缓存避免重复 fork su 进程。
 * 用 `su -c id` 探测，输出含 `uid=0` 视为 root 可用。
 */
object RootProbe {

    private const val CACHE_TTL_MS = 5_000L
    private const val PROBE_TIMEOUT_MS = 3_000L
    private val cache = AtomicReference<Pair<Long, Boolean>?>(null)

    suspend fun hasRoot(forceRefresh: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = cache.get()
        if (!forceRefresh && cached != null && now - cached.first < CACHE_TTL_MS) {
            return@withContext cached.second
        }
        val result = runCatching {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
            try {
                // 并发读取 stdout/stderr，避免 su 输出过多时管道写满卡死；
                // 超时后 destroyForcibly 强杀，不再依赖阻塞的 readText。
                val outcome = runProcessWithTimeout(
                    stdout = process.inputStream,
                    stderr = process.errorStream,
                    timeoutMs = PROBE_TIMEOUT_MS,
                    waitForExit = { process.waitFor() },
                    terminate = { process.destroyForcibly() }
                )
                !outcome.timedOut &&
                    outcome.exitCode == 0 &&
                    outcome.stdout.contains("uid=0")
            } finally {
                runCatching { process.destroy() }
            }
        }.getOrElse {
            Timber.d("RootProbe: su not available")
            false
        }
        cache.set(now to result)
        result
    }
}
