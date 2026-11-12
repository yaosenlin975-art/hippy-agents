package com.lin.hippyagent.core.security.provenance

/** 工具在「本轮已读外部内容」时的受管档位（参考 mercury-agent tool-guard.ts 的 GuardTier）。 */
enum class ToolTier {
    /** 持久化 / 提权 / 改本机状态。 */
    CONTROL,

    /** 发给其他人或设备外。 */
    OUTBOUND,

    /** 有后果但日常，只在确认发现注入时拦。 */
    STRICT,

    /** 只是读入外部内容。 */
    SOURCE,

    /** 与外部内容无关。 */
    NONE
}

object ToolTierClassifier {

    private val CONTROL = setOf(
        "write_file", "edit_file", "append_file", "delete_file", "execute_shell",
        "cron", "schedule_task", "set_alarm", "write_calendar", "write_clipboard",
        "screen_interact", "install_skill", "create_skill", "save_memory"
    )
    private val OUTBOUND = setOf(
        "send_file_to_user", "send_image_to_user", "send_notification", "notification_reply",
        "send_message", "send_email", "http_request"
    )
    private val STRICT = setOf(
        "web_fetch", "browser", "delegate_task", "dispatch_bot", "generate_image"
    )
    private val SOURCE = setOf(
        "read_file", "list_directory", "read_logcat", "web_search", "web_fetch", "browser",
        "read_clipboard", "notification_read", "read_calendar", "contact_list", "contact_search"
    )

    fun tierOf(toolName: String): ToolTier = when (toolName) {
        in CONTROL -> ToolTier.CONTROL
        in OUTBOUND -> ToolTier.OUTBOUND
        in STRICT -> ToolTier.STRICT
        else -> ToolTier.NONE
    }

    /** 结果属于外部内容（网页 / 文件 / 搜索结果 / 他人消息）。 */
    fun isSourceTool(toolName: String): Boolean = toolName in SOURCE
}

/** 出站开关与白名单。默认开启；宿主如需关闭可显式配置。 */
data class ProvenanceConfig(
    val enabled: Boolean = true,
    /** 允许免审外发的主机（如自家 API），小写比较。 */
    val trustedHosts: Set<String> = emptySet()
)

enum class GateAction { ALLOW, REQUIRE_APPROVAL, BLOCK }

data class GateDecision(
    val action: GateAction,
    val reason: String? = null,
    val leak: ExfilHeuristics.Leak? = null,
    val exposureSummary: String? = null
) {
    val allowed: Boolean get() = action == GateAction.ALLOW
}

/**
 * 出站操作审批判定。
 *
 * 规则（与 mercury-agent 一致）：
 * - 本轮没读外部内容 → 一律放行，不打扰。
 * - 读到过外部内容 → 持久化/提权/外发类动作强制二次确认（不受「始终允许」规则豁免）。
 * - 确认发现「写给 AI 的指令」时，fetch / 委派这类有后果的动作也要确认。
 * - 地址本身携带数据（凭证形态 / 高熵块 / 长子域 / 上传式命令）→ 直接拦截，不管是否发现注入。
 */
object OutboundGuard {

    fun decide(
        toolName: String,
        arguments: Map<String, Any>,
        snapshot: ProvenanceSnapshot,
        config: ProvenanceConfig = ProvenanceConfig()
    ): GateDecision {
        if (!config.enabled) return GateDecision(GateAction.ALLOW)
        if (!snapshot.tainted) return GateDecision(GateAction.ALLOW)

        val leak = ExfilHeuristics.findLeak(toolName, arguments, snapshot.seenUrls, config.trustedHosts)
        if (leak != null) {
            return GateDecision(
                action = GateAction.BLOCK,
                reason = "检测到疑似数据外泄（${leak.reason}）：${leak.target}",
                leak = leak,
                exposureSummary = snapshot.describe()
            )
        }

        val gated = when (ToolTierClassifier.tierOf(toolName)) {
            ToolTier.CONTROL, ToolTier.OUTBOUND -> true
            ToolTier.STRICT -> snapshot.suspicious
            ToolTier.SOURCE, ToolTier.NONE -> false
        }
        if (!gated) return GateDecision(GateAction.ALLOW)

        val why = if (snapshot.suspicious) {
            "本轮读到过含隐藏指令的外部内容"
        } else {
            "本轮读到过外部内容"
        }
        return GateDecision(
            action = GateAction.REQUIRE_APPROVAL,
            reason = "$why，$toolName 属于${
                when (ToolTierClassifier.tierOf(toolName)) {
                    ToolTier.OUTBOUND -> "外发"
                    ToolTier.CONTROL -> "持久化/提权"
                    else -> "有后果"
                }
            }动作，需要你确认",
            exposureSummary = snapshot.describe()
        )
    }
}
