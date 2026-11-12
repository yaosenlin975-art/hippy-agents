package com.lin.hippyagent.core.tools

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

/**
 * 按文件路径分组的读写锁。
 *
 * - 读之间可并行；读与写、写与写互斥；
 * - 写等待优先（避免写者饥饿）：存在等待写者时新读请求排队；
 * - [cleanup] 只回收「无人持有且无等待者」的条目，避免回收后同一路径出现两把锁。
 */
class FileLockManager(
    private val lockTimeoutMs: Long = 30_000L
) {
    private val locks = ConcurrentHashMap<String, Entry>()

    private val canonicalPathCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean {
            return size > 256
        }
    }

    @Synchronized
    private fun getCachedCanonicalPath(path: String): String {
        canonicalPathCache[path]?.let { return it }
        val canonical = runCatching { java.io.File(path).canonicalPath }.getOrDefault(path)
        canonicalPathCache[path] = canonical
        return canonical
    }

    private fun getEntry(path: String): Entry = locks.computeIfAbsent(path) { Entry() }

    suspend fun <T> withReadLock(path: String, block: suspend () -> T): T? {
        val canonicalPath = getCachedCanonicalPath(path)
        val entry = getEntry(canonicalPath)
        val acquired = withTimeoutOrNull(lockTimeoutMs) { entry.acquireRead() } != null
        if (!acquired) {
            Timber.w("FileLockManager: read lock timeout for $canonicalPath")
            return null
        }
        return try {
            block()
        } finally {
            entry.releaseRead()
        }
    }

    suspend fun <T> withWriteLock(path: String, block: suspend () -> T): T? {
        val canonicalPath = getCachedCanonicalPath(path)
        val entry = getEntry(canonicalPath)
        val acquired = withTimeoutOrNull(lockTimeoutMs) { entry.acquireWrite() } != null
        if (!acquired) {
            Timber.w("FileLockManager: write lock timeout for $canonicalPath")
            return null
        }
        return try {
            block()
        } finally {
            entry.releaseWrite()
        }
    }

    fun cleanup() {
        locks.entries.removeIf { (_, entry) ->
            // 只有拿到状态锁且确认空闲时才移除；拿不到锁说明正有人进出，保留条目。
            if (!entry.guard.tryLock()) return@removeIf false
            try {
                entry.isIdle()
            } finally {
                entry.guard.unlock()
            }
        }
        synchronized(this) {
            canonicalPathCache.clear()
        }
    }

    private class Entry {
        val guard = Mutex()
        private var readers = 0
        private var writing = false
        private val readerWaiters = mutableListOf<Waiter>()
        private val writerWaiters = ArrayDeque<Waiter>()

        private class Waiter {
            val deferred = CompletableDeferred<Unit>()
        }

        fun isIdle(): Boolean =
            readers == 0 && !writing && readerWaiters.isEmpty() && writerWaiters.isEmpty()

        suspend fun acquireRead() {
            val waiter = guard.withLock {
                if (!writing && writerWaiters.isEmpty()) {
                    readers++
                    null
                } else {
                    Waiter().also { readerWaiters.add(it) }
                }
            } ?: return
            try {
                waiter.deferred.await()
            } catch (e: Throwable) {
                withContext(NonCancellable) {
                    guard.withLock {
                        if (!readerWaiters.remove(waiter)) {
                            // 已被唤醒但未及进入：归还读名额，避免计数泄漏
                            readers--
                            if (readers == 0) grantWriterLocked()
                        }
                    }
                }
                throw e
            }
        }

        suspend fun releaseRead() {
            guard.withLock {
                readers--
                if (readers == 0) grantWriterLocked()
            }
        }

        suspend fun acquireWrite() {
            val waiter = guard.withLock {
                if (!writing && readers == 0) {
                    writing = true
                    null
                } else {
                    Waiter().also { writerWaiters.add(it) }
                }
            } ?: return
            try {
                waiter.deferred.await()
            } catch (e: Throwable) {
                withContext(NonCancellable) {
                    guard.withLock {
                        if (!writerWaiters.remove(waiter)) {
                            // 已获授但未及进入：直接释放写锁并交给下一个等待者
                            writing = false
                            if (writerWaiters.isNotEmpty()) grantWriterLocked() else grantReadersLocked()
                        } else if (writerWaiters.isEmpty()) {
                            // 撤销的是最后一个写等待者：此前被挡住的读请求可以放行
                            grantReadersLocked()
                        }
                    }
                }
                throw e
            }
        }

        suspend fun releaseWrite() {
            guard.withLock {
                writing = false
                if (writerWaiters.isNotEmpty()) grantWriterLocked() else grantReadersLocked()
            }
        }

        private fun grantWriterLocked() {
            if (readers != 0 || writing) return
            val next = writerWaiters.removeFirstOrNull() ?: return
            writing = true
            next.deferred.complete(Unit)
        }

        private fun grantReadersLocked() {
            if (writing || readerWaiters.isEmpty()) return
            readers += readerWaiters.size
            readerWaiters.forEach { it.deferred.complete(Unit) }
            readerWaiters.clear()
        }
    }
}
