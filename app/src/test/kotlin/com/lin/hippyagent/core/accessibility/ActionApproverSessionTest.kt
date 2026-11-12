package com.lin.hippyagent.core.accessibility

import android.content.Context
import android.content.SharedPreferences
import com.lin.hippyagent.core.security.RiskLevel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 会话批准回归：同一 key 只允许 StringSet 读写，历史 boolean 脏数据不得抛 ClassCastException。
 */
class ActionApproverSessionTest {

    private val sessionKey = "session_approved_actions"

    private fun approver(prefs: SharedPreferences): ActionApprover {
        val context = mockk<Context>()
        every { context.getSharedPreferences(any(), any()) } returns prefs
        return ActionApprover(context)
    }

    private fun mediumClick(target: String = "btn") =
        ApprovalRequest("click", target, null, RiskLevel.MEDIUM, "com.example.app")

    @Test
    fun sessionApprovedSet_allowsSameRiskActionWithoutThrowing() = runTest {
        val prefs = FakeSharedPreferences()
        prefs.edit().putStringSet(sessionKey, mutableSetOf("click@com.example.app")).apply()

        assertTrue(approver(prefs).approve(mediumClick()))
    }

    @Test
    fun approvedInSession_isReusedOnNextApproval() = runTest {
        val prefs = FakeSharedPreferences()
        val approver = approver(prefs)

        val first = backgroundScope.async { approver.approve(mediumClick()) }
        approver.pendingRequest.first { it != null }
        approver.respond(ApprovalResult(approved = true, duration = ApprovalDuration.SESSION))
        assertTrue(first.await())

        // 第二次同类动作直接放行，不抛 ClassCastException
        assertTrue(approver.approve(mediumClick("btn-2")))
    }

    @Test
    fun legacyBooleanValue_isClearedInsteadOfCrashing() = runTest {
        val prefs = FakeSharedPreferences()
        prefs.edit().putBoolean(sessionKey, true).apply()

        // 不应抛异常；脏数据清掉后按未批准处理（等待超时返回 false）
        assertFalse(approver(prefs).approve(mediumClick()))
        assertFalse(prefs.contains(sessionKey))
    }
}

/** 内存版 SharedPreferences：按 Android 语义在类型不匹配时抛 ClassCastException */
private class FakeSharedPreferences : SharedPreferences {

    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = HashMap(values)

    override fun getString(key: String?, defValue: String?): String? =
        when (val v = values[key]) {
            null -> defValue
            is String -> v
            else -> throw ClassCastException("$v cannot be cast to String")
        }

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        when (val v = values[key]) {
            null -> defValues
            is MutableSet<*> -> @Suppress("UNCHECKED_CAST") (v as MutableSet<String>)
            else -> throw ClassCastException("$v cannot be cast to Set")
        }

    override fun getInt(key: String?, defValue: Int): Int =
        when (val v = values[key]) {
            null -> defValue
            is Int -> v
            else -> throw ClassCastException("$v cannot be cast to Integer")
        }

    override fun getLong(key: String?, defValue: Long): Long =
        when (val v = values[key]) {
            null -> defValue
            is Long -> v
            else -> throw ClassCastException("$v cannot be cast to Long")
        }

    override fun getFloat(key: String?, defValue: Float): Float =
        when (val v = values[key]) {
            null -> defValue
            is Float -> v
            else -> throw ClassCastException("$v cannot be cast to Float")
        }

    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        when (val v = values[key]) {
            null -> defValue
            is Boolean -> v
            else -> throw ClassCastException("$v cannot be cast to Boolean")
        }

    override fun contains(key: String?): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = FakeEditor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    private inner class FakeEditor : SharedPreferences.Editor {

        private val updates = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearRequested = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            updates[key!!] = value
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            updates[key!!] = values?.toMutableSet()
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
            updates[key!!] = value
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
            updates[key!!] = value
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
            updates[key!!] = value
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            updates[key!!] = value
        }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            removals.add(key!!)
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearRequested = true
        }

        override fun commit(): Boolean {
            write()
            return true
        }

        override fun apply() = write()

        private fun write() {
            if (clearRequested) values.clear()
            removals.forEach { values.remove(it) }
            updates.forEach { (k, v) -> values[k] = v }
        }
    }
}
