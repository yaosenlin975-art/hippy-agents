package com.lin.hippyagent.core.hooks.system

import kotlinx.coroutines.sync.Semaphore

/**
 * 系统事件并发闸门：同一时刻只允许一个系统事件驱动的 Agent 回合在跑。
 *
 * 系统广播（亮屏/网络变化/装包）可能在短时间连续到达；[SystemHookManager] 只按类型做时间窗去重，
 * 不去重不同事件类型之间的并发，因此这里再加一道「在飞回合数」上限，超限直接丢弃。
 */
internal class SystemEventGate(maxConcurrent: Int = 1) {

    private val semaphore = Semaphore(maxConcurrent)

    fun tryEnter(): Boolean = semaphore.tryAcquire()

    fun exit() {
        semaphore.release()
    }
}
