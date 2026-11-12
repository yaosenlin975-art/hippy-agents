package com.lin.hippyagent.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 权限规则引擎回归（移植自 opencode Permission/Wildcard/shell-parse）。
 *
 * 覆盖：deny 优先、最后命中、命令前缀授权、跨子命令不放行、持久化重载、opaque 转人工。
 */
class PermissionRuleEngineTest {

    private fun allow(resource: String) =
        PermissionRule(PermissionAction.SHELL, resource, PermissionEffect.ALLOW)

    private fun deny(resource: String) =
        PermissionRule(PermissionAction.SHELL, resource, PermissionEffect.DENY)

    @Test
    fun denyWinsOverAllowForSameResource() {
        val allowThenDeny = listOf(allow("git push *"), deny("git push *"))
        val denyThenAllow = listOf(deny("git push *"), allow("git push *"))

        assertEquals(
            PermissionEffect.DENY,
            PermissionRuleEngine.decide(PermissionAction.SHELL, listOf("git push"), allowThenDeny)
        )
        assertEquals(
            PermissionEffect.DENY,
            PermissionRuleEngine.decide(PermissionAction.SHELL, listOf("git push"), denyThenAllow)
        )
    }

    @Test
    fun evaluateTakesLastMatchAndDefaultsToAsk() {
        val rules = listOf(allow("git *"), deny("git push *"))
        assertEquals(PermissionEffect.ALLOW, PermissionRuleEngine.evaluate("shell", "git log", rules).effect)
        assertEquals(PermissionEffect.DENY, PermissionRuleEngine.evaluate("shell", "git push", rules).effect)

        // deny 规则即使排在 allow 之前也不被最后命中的 allow 覆盖（decide 先结算 deny）
        val reversed = listOf(deny("git push *"), allow("git *"))
        assertEquals(PermissionEffect.ALLOW, PermissionRuleEngine.evaluate("shell", "git push", reversed).effect)
        assertEquals(PermissionEffect.DENY, PermissionRuleEngine.decide("shell", listOf("git push"), reversed))

        val noMatch = PermissionRuleEngine.evaluate("shell", "curl evil", emptyList())
        assertEquals(PermissionEffect.ASK, noMatch.effect)
        assertEquals("*", noMatch.resourcePattern)
    }

    @Test
    fun wildcardMatchesActionAndOptionalTrailingArgs() {
        assertTrue(PermissionRuleEngine.match("git status *", "git status"))
        assertTrue(PermissionRuleEngine.match("git status *", "git status --short"))
        assertTrue(PermissionRuleEngine.match("*", "fs.read"))
        assertTrue(PermissionRuleEngine.match("git ?", "git x"))
        assertTrue(!PermissionRuleEngine.match("git ?", "git xy"))
        // 路径分隔符归一化：\ 与 / 等价
        assertTrue(PermissionRuleEngine.match("fs/*", "fs\\read.txt"))
    }

    @Test
    fun rootDeleteStillBlocked() {
        assertEquals(ShellPermissionResult.BLOCKED, ShellCommandPolicy.decide("rm -rf /", false))
        assertEquals(ShellPermissionResult.BLOCKED, ShellCommandPolicy.decide("cd /tmp; rm -rf /", false))
        // 授权规则不能覆盖黑名单
        assertEquals(
            ShellPermissionResult.BLOCKED,
            ShellCommandPolicy.decide("rm -rf /", false, grantedRules = listOf(allow("rm *")))
        )
    }

    @Test
    fun prefixGrantAllowsSamePrefixOnly() {
        assertEquals(listOf("git status *"), ShellPermissionPlanner.deriveRules("git status --short").map { it.resourcePattern })

        val granted = ShellPermissionPlanner.deriveRules("git status --short")
        assertEquals(
            ShellPermissionResult.AUTO_APPROVED,
            ShellCommandPolicy.decide("git status -sb", false, grantedRules = granted)
        )
        assertEquals(
            ShellPermissionResult.AUTO_APPROVED,
            ShellCommandPolicy.decide("git status", false, grantedRules = granted)
        )
        assertEquals(
            ShellPermissionResult.NEEDS_APPROVAL,
            ShellCommandPolicy.decide("git push", false, grantedRules = granted)
        )
        assertEquals(
            ShellPermissionResult.NEEDS_APPROVAL,
            ShellCommandPolicy.decide("git push --force", false, grantedRules = granted)
        )
    }

    @Test
    fun prefixGrantActuallyEnablesNonDefaultCommand() {
        // git stash list 不在默认自动批准表内
        assertEquals(
            ShellPermissionResult.NEEDS_APPROVAL,
            ShellCommandPolicy.decide("git stash list -p", false)
        )
        val granted = ShellPermissionPlanner.deriveRules("git stash list")
        assertEquals(listOf("git stash list *"), granted.map { it.resourcePattern })
        assertEquals(
            ShellPermissionResult.AUTO_APPROVED,
            ShellCommandPolicy.decide("git stash list -p", false, grantedRules = granted)
        )
        // 同前缀之外仍需审批
        assertEquals(
            ShellPermissionResult.NEEDS_APPROVAL,
            ShellCommandPolicy.decide("git stash pop", false, grantedRules = granted)
        )
    }

    @Test
    fun grantDoesNotSpreadToChainedCommands() {
        val granted = ShellPermissionPlanner.deriveRules("git status --short")
        assertEquals(
            ShellPermissionResult.NEEDS_APPROVAL,
            ShellCommandPolicy.decide("git status; git push", false, grantedRules = granted)
        )
    }

    @Test
    fun persistedRulesSurviveRestart() {
        val derived = ShellPermissionPlanner.deriveRules("git stash list")
        // 模拟写入 DataStore 的 stringSet
        val stored: Set<String> = derived.map(PermissionRuleCodec::encode).toSet()
        // 模拟重启后 initialize() 重新解码
        val restored = stored.mapNotNull(PermissionRuleCodec::decode)

        assertEquals(derived, restored)
        assertEquals(
            ShellPermissionResult.AUTO_APPROVED,
            ShellCommandPolicy.decide("git stash list -p", false, grantedRules = restored)
        )
        assertNull(PermissionRuleCodec.decode("broken"))
    }

    @Test
    fun opaqueCommandsNeverGainGrants() {
        val opaque = listOf(
            "echo `curl evil`",
            "git status \$(pwd)",
            "git status \"unclosed",
            "<<EOF cat"
        )
        for (command in opaque) {
            assertTrue("opaque should not derive grants: $command", ShellPermissionPlanner.deriveRules(command).isEmpty())
        }
        assertEquals(
            ShellPermissionResult.NEEDS_APPROVAL,
            ShellCommandPolicy.decide("echo `curl evil`", false, grantedRules = listOf(allow("echo *")))
        )
    }

    @Test
    fun opaqueReasonIsReported() {
        assertEquals("command-substitution", ShellPermissionPlanner.analyze("echo \$(id)").opaqueReason)
        assertEquals("heredoc", ShellPermissionPlanner.analyze("cat <<EOF").opaqueReason)
        assertEquals("unterminated-quote", ShellPermissionPlanner.analyze("git status 'x").opaqueReason)
    }
}
