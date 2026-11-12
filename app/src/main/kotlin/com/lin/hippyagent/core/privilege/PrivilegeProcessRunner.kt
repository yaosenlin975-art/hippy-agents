package com.lin.hippyagent.core.privilege

import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicReference

/**
 * 特权通道（Shizuku / Root）共用的带超时进程执行封装。
 *
 * 修复点：旧实现先串行把 stdout、stderr 读到 EOF 再 `waitFor()`，当 stderr
 * 输出超过 OS 管道缓冲区（通常 64KB，如 dumpsys 报错、logcat）时，进程阻塞在
 * 写管道上永不退出，`waitFor()` 也永不返回；`withTimeoutOrNull` 又无法中断
 * 阻塞中的 `readText()`。
 *
 * 这里让 stdout、stderr 各由一个后台线程并发消费，退出码在第三个线程等待；
 * 超时后调用 [terminate]（通常是 `destroy` / `destroyForcibly`）兜底强杀，
 * 再在宽限期内收尾读取线程并返回已读到的部分输出。
 *
 * 注意：本函数不关闭传入的流，调用方需在返回后自行关闭。
 */
internal data class PrivilegedProcessResult(
    val stdout: String,
    val stderr: String,
    val exitCode: Int?,
    val timedOut: Boolean
)

internal fun runProcessWithTimeout(
    stdout: InputStream,
    stderr: InputStream,
    timeoutMs: Long,
    waitForExit: () -> Int,
    terminate: () -> Unit,
    joinTimeoutMs: Long = 2_000L
): PrivilegedProcessResult {
    val stdoutBuffer = StringBuilder()
    val stderrBuffer = StringBuilder()
    val stdoutReader = startStreamReader("privilege-stdout-reader", stdout, stdoutBuffer)
    val stderrReader = startStreamReader("privilege-stderr-reader", stderr, stderrBuffer)
    val exitCode = AtomicReference<Int?>(null)
    val exitWaiter = Thread({
        exitCode.set(runCatching(waitForExit).getOrNull())
    }, "privilege-exit-waiter").apply {
        isDaemon = true
        start()
    }

    exitWaiter.join(timeoutMs)
    val timedOut = exitWaiter.isAlive
    if (timedOut) {
        runCatching { terminate() }
        joinQuietly(exitWaiter, joinTimeoutMs)
    }
    joinQuietly(stdoutReader, joinTimeoutMs)
    joinQuietly(stderrReader, joinTimeoutMs)

    return PrivilegedProcessResult(
        stdout = snapshot(stdoutBuffer),
        stderr = snapshot(stderrBuffer),
        exitCode = exitCode.get(),
        timedOut = timedOut
    )
}

private fun startStreamReader(name: String, stream: InputStream, sink: StringBuilder): Thread =
    Thread({
        try {
            InputStreamReader(stream).use { reader ->
                val buffer = CharArray(8 * 1024)
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        synchronized(sink) { sink.append(buffer, 0, read) }
                    }
                }
            }
        } catch (e: Exception) {
            // 进程被强杀会关闭管道，读取中断属预期行为
        }
    }, name).apply {
        isDaemon = true
        start()
    }

private fun joinQuietly(thread: Thread, timeoutMs: Long) {
    try {
        thread.join(timeoutMs)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
    }
}

private fun snapshot(buffer: StringBuilder): String = synchronized(buffer) { buffer.toString() }
