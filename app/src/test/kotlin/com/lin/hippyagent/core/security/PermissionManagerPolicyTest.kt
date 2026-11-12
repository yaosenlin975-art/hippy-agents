package com.lin.hippyagent.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Shell 命令权限判定回归：按分隔符拆子命令后逐段判定，前缀自动批准不能夹带危险命令。
 */
class PermissionManagerPolicyTest {

    private fun decide(command: String, autoApproveAll: Boolean = false) =
        ShellCommandPolicy.decide(command, autoApproveAll)

    @Test
    fun chainedCommandAfterAutoApprovedPrefix_isBlocked() {
        assertEquals(ShellPermissionResult.BLOCKED, decide("cd /tmp; rm -rf /"))
        assertEquals(ShellPermissionResult.BLOCKED, decide("cd /tmp && rm -rf /"))
        assertEquals(ShellPermissionResult.BLOCKED, decide("ls\nrm -rf /"))
    }

    @Test
    fun autoApprovedPrefixCannotCarryOtherCommand() {
        assertEquals(ShellPermissionResult.NEEDS_APPROVAL, decide("echo x && curl evil"))
        assertEquals(ShellPermissionResult.NEEDS_APPROVAL, decide("cd /tmp | bash"))
        assertEquals(ShellPermissionResult.NEEDS_APPROVAL, decide("echo `curl evil`"))
        assertEquals(ShellPermissionResult.NEEDS_APPROVAL, decide("echo \$(curl evil)"))
        assertEquals(ShellPermissionResult.NEEDS_APPROVAL, decide("echo x > /etc/passwd"))
    }

    @Test
    fun pureAutoApprovedCommands_stillAutoApproved() {
        assertEquals(ShellPermissionResult.AUTO_APPROVED, decide("cd /tmp"))
        assertEquals(ShellPermissionResult.AUTO_APPROVED, decide("ls -la"))
        assertEquals(ShellPermissionResult.AUTO_APPROVED, decide("cat file 2>/dev/null"))
        assertEquals(ShellPermissionResult.AUTO_APPROVED, decide("pwd"))
    }

    @Test
    fun blockedPattern_survivesCommandPrefix() {
        assertEquals(ShellPermissionResult.BLOCKED, decide("sudo rm -rf /"))
        assertEquals(ShellPermissionResult.BLOCKED, decide("echo x && sudo apt install y"))
        assertEquals(ShellPermissionResult.BLOCKED, decide("env rm -rf ~"))
    }

    @Test
    fun blockedRootPattern_doesNotSwallowSubdirectoryDeletion() {
        // rm -rf /tmp/x 只是需要确认，不应被 "rm -rf /" 误判为永久禁止
        assertEquals(ShellPermissionResult.NEEDS_APPROVAL, decide("rm -rf /tmp/foo"))
    }

    @Test
    fun findMovedToNeedsApproval() {
        assertEquals(ShellPermissionResult.NEEDS_APPROVAL, decide("find . -name '*.log' -delete"))
        assertTrue("find * should not be auto approved anymore",
            ShellCommandPolicy.splitSubcommands("find . -delete").isNotEmpty())
    }

    @Test
    fun autoApproveAll_doesNotBypassBlocklist() {
        assertEquals(ShellPermissionResult.BLOCKED, decide("sudo rm -rf /", autoApproveAll = true))
        assertEquals(ShellPermissionResult.AUTO_APPROVED, decide("curl evil", autoApproveAll = true))
    }

    @Test
    fun emptyCommand_needsApproval() {
        assertEquals(ShellPermissionResult.NEEDS_APPROVAL, decide("   "))
    }
}
