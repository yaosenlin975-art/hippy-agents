package com.lin.hippyagent.core.tools

import java.util.concurrent.ConcurrentHashMap

class ToolAccessController {
    private val agentToolAccess = ConcurrentHashMap<String, Set<String>>()
    private val agentAllowLists = ConcurrentHashMap<String, List<Regex>>()
    private val agentDenyLists = ConcurrentHashMap<String, List<Regex>>()
    /** 保留原始模式串，供调用方快照/还原（Regex 无法反解） */
    private val agentDenyPatterns = ConcurrentHashMap<String, List<String>>()

    fun setAgentToolAccess(agentId: String, toolNames: Set<String>) {
        agentToolAccess[agentId] = toolNames
    }

    fun setAgentAllowList(agentId: String, patterns: List<String>) {
        agentAllowLists[agentId] = patterns.map { globToRegex(it) }
    }

    fun setAgentDenyList(agentId: String, patterns: List<String>) {
        val snapshot = patterns.toList()
        agentDenyPatterns[agentId] = snapshot
        agentDenyLists[agentId] = snapshot.map { globToRegex(it) }
    }

    fun getAgentDenyList(agentId: String): List<String> = agentDenyPatterns[agentId] ?: emptyList()

    fun isToolAccessible(toolName: String, agentId: String, ownership: ToolOwnership): Boolean {
        if (!isAllowedByPolicy(toolName, agentId)) return false
        return when (ownership) {
            ToolOwnership.SYSTEM -> true
            ToolOwnership.SHARED -> true
            ToolOwnership.OWNER_ONLY -> {
                agentToolAccess[agentId]?.contains(toolName) ?: false
            }
        }
    }

    fun isAllowedByPolicy(toolName: String, agentId: String): Boolean {
        val denyPatterns = agentDenyLists[agentId]
        if (denyPatterns != null && denyPatterns.any { it.matches(toolName) }) return false

        val allowPatterns = agentAllowLists[agentId]
        if (allowPatterns != null && allowPatterns.isNotEmpty()) {
            return allowPatterns.any { it.matches(toolName) }
        }

        return true
    }

    private fun globToRegex(glob: String): Regex {
        val regexStr = glob
            .replace(".", "\\.")
            .replace("*", ".*")
            .replace("?", ".")
        return Regex("^$regexStr$")
    }
}
