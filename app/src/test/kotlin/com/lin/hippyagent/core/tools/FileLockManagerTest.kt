package com.lin.hippyagent.core.tools

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 回归测试：FileLockManager 读写锁分离与 cleanup 回收条件（M9）。
 *
 * 旧实现读与写共用同一把 Mutex（读被串行化），且 cleanup 只看 isLocked，
 * 会在仍有等待者时回收条目，导致同一路径出现两把锁。
 */
class FileLockReadConcurrencyTest {

    @Test
    fun `两个读可以同时进入`() = runBlocking {
        val manager = FileLockManager(lockTimeoutMs = 5_000)
        val entered = AtomicInteger()
        val bothEntered = CompletableDeferred<Unit>()

        val readers = (0 until 2).map {
            async(Dispatchers.Default) {
                manager.withReadLock("build/tmp/file-lock-read.txt") {
                    if (entered.incrementAndGet() == 2) bothEntered.complete(Unit)
                    // 若读被串行化，第一个读会在这里等到超时，测试失败
                    withTimeout(2_000) { bothEntered.await() }
                }
            }
        }
        val results = readers.awaitAll()

        assertTrue("两个读都必须成功进入临界区", results.all { it != null })
        assertEquals(2, entered.get())
    }
}

class FileLockCleanupRaceTest {

    @Test
    fun `持锁且有等待者时 cleanup 不移除 entry`() = runBlocking {
        val manager = FileLockManager(lockTimeoutMs = 5_000)
        val path = "build/tmp/file-lock-cleanup.txt"
        val holderEntered = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()
        val waiterStarted = CompletableDeferred<Unit>()

        val holder = launch(Dispatchers.Default) {
            manager.withWriteLock(path) {
                holderEntered.complete(Unit)
                releaseHolder.await()
            }
        }
        holderEntered.await()

        val waiter = launch(Dispatchers.Default) {
            waiterStarted.complete(Unit)
            manager.withWriteLock(path) { }
        }
        waiterStarted.await()
        // 给等待者一点时间进入等待队列（不断言具体时序，只影响覆盖度）
        delay(100)

        manager.cleanup()
        assertEquals("有持有者/等待者时不得回收 entry", 1, lockEntryCount(manager))

        releaseHolder.complete(Unit)
        holder.join()
        waiter.join()

        manager.cleanup()
        assertEquals("全部释放后应能回收空条目", 0, lockEntryCount(manager))
    }

    @Suppress("UNCHECKED_CAST")
    private fun lockEntryCount(manager: FileLockManager): Int {
        val field = FileLockManager::class.java.getDeclaredField("locks")
        field.isAccessible = true
        return (field.get(manager) as ConcurrentHashMap<String, *>).size
    }
}
