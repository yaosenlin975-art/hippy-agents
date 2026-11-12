package com.lin.hippyagent.core.context

/**
 * 压缩摘要的固定字段格式（路线图 #5）。
 *
 * [SECTIONS] 的声明顺序即摘要输出顺序；标题在摘要里唯一出现一次，
 * 下游用 `## <标题>` 即可稳定解析。system prompt 与 user prompt 都从这里取字段，
 * 避免两处模板漂移。
 */
object CompactionSummaryFormat {

    /** 当前目标：正在做的事与达成标准 */
    const val GOAL = "当前目标"

    /** 已完成：已经落地并验证过的事项 */
    const val COMPLETED = "已完成"

    /** 待办：尚未完成、后续必须继续的工作 */
    const val PENDING = "待办"

    /** 关键决策与约束：已做出的取舍、用户偏好、不可违反的约束 */
    const val DECISIONS = "关键决策与约束"

    /** 涉及文件与路径：改动或引用的文件、目录、命令 */
    const val FILES = "涉及文件与路径"

    /** 未解决问题：错误、失败、待确认项 */
    const val OPEN_ISSUES = "未解决问题"

    /** 下一步：紧接着要执行的动作 */
    const val NEXT_STEP = "下一步"

    /** 固定字段顺序，供模板生成与解析共用 */
    val SECTIONS: List<String> = listOf(
        GOAL,
        COMPLETED,
        PENDING,
        DECISIONS,
        FILES,
        OPEN_ISSUES,
        NEXT_STEP
    )

    /**
     * 输出模板：标题 + 填写要求。
     * 要求每段用 bullet point，保留标识符/路径/数字原文，无内容写“无”。
     */
    val TEMPLATE: String = SECTIONS.joinToString("\n\n") { section ->
        "## $section\n- ${hintOf(section)}"
    }

    /**
     * 按固定字段解析摘要。
     *
     * 只收集 [SECTIONS] 中声明的标题；正文取到下一个 `##` 标题为止。
     * 返回顺序与输入顺序一致（LinkedHashMap），缺失字段不出现在结果里。
     */
    fun parse(summary: String): Map<String, String> {
        val headings = HEADING.findAll(summary).toList()
        val result = LinkedHashMap<String, String>()
        headings.forEachIndexed { index, heading ->
            val title = heading.groupValues[1].trim()
            if (title !in SECTIONS) return@forEachIndexed
            val bodyStart = heading.range.last + 1
            val bodyEnd = headings.getOrNull(index + 1)?.range?.first ?: summary.length
            result[title] = summary.substring(bodyStart, bodyEnd).trim()
        }
        return result
    }

    /** 摘要里缺失的固定字段（用于下游校验字段齐全） */
    fun missingSections(summary: String): List<String> {
        val parsed = parse(summary)
        return SECTIONS.filter { parsed[it].isNullOrBlank() }
    }

    private fun hintOf(section: String): String = when (section) {
        GOAL -> "一句话说明正在做的事与达成标准"
        COMPLETED -> "已完成的事项，保留关键结果"
        PENDING -> "尚未完成、后续必须继续的工作"
        DECISIONS -> "已做出的取舍、用户偏好、不可违反的约束"
        FILES -> "改动或引用的文件、目录、命令，路径原样保留"
        OPEN_ISSUES -> "错误、失败、待确认项；没有写“无”"
        NEXT_STEP -> "紧接着要执行的动作"
        else -> ""
    }

    private val HEADING = Regex("""(?m)^##\s+(.+?)\s*$""")
}
