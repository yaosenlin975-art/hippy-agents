package com.lin.hippyagent.core.model.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingBudgetTest {

    @Test
    fun `未配置预算时始终放行且无告警`() {
        val result = BudgetManager().checkBudget(usedUsd = 999f)
        assertTrue(result.passed)
        assertFalse(result.warningTriggered)
        assertNull(result.budgetUsd)
    }

    @Test
    fun `用量低于 80 百分比不告警`() {
        val result = BudgetManager(budgetUsd = 1f).checkBudget(usedUsd = 0.79f)
        assertTrue(result.passed)
        assertFalse(result.warningTriggered)
        assertEquals(1f, result.budgetUsd)
    }

    @Test
    fun `用量达到 80 百分比触发一次告警`() {
        val manager = BudgetManager(budgetUsd = 1f)

        val first = manager.checkBudget(usedUsd = 0.80f)
        assertTrue(first.passed)
        assertTrue(first.warningTriggered)

        val second = manager.checkBudget(usedUsd = 0.85f)
        assertTrue(second.passed)
        assertFalse(second.warningTriggered)
    }

    @Test
    fun `用量达到预算时判定超支`() {
        val result = BudgetManager(budgetUsd = 2f).checkBudget(usedUsd = 2f)
        assertFalse(result.passed)
        assertTrue(result.warningTriggered)
    }

    @Test
    fun `重设预算后告警状态重置`() {
        val manager = BudgetManager(budgetUsd = 1f)
        assertTrue(manager.checkBudget(0.8f).warningTriggered)

        manager.setBudget(2f)
        assertTrue(manager.checkBudget(1.6f).warningTriggered)
    }

    @Test
    fun `清空预算后恢复无预算放行`() {
        val manager = BudgetManager(budgetUsd = 1f)
        manager.checkBudget(1.5f)

        manager.setBudget(null)
        val result = manager.checkBudget(usedUsd = 100f)
        assertTrue(result.passed)
        assertFalse(result.warningTriggered)
        assertNull(result.budgetUsd)
    }
}
