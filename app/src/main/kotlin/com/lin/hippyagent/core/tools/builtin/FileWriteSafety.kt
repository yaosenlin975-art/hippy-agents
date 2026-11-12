package com.lin.hippyagent.core.tools.builtin

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 文件写入安全（移植自 deepseek-harness `fs-observation-policy` 与 opencode `tool/plugin/edit`）。
 *
 * - 会话级「已读版本」记录：写/改已存在的文件前必须先读过且版本一致，避免子 Agent 或外部改动被静默覆盖。
 * - 编辑匹配三段式：精确 → 引号/破折号/不间断空格归一 → 逐行 trimEnd。
 * - 失败码：`FS_NOT_OBSERVED`（未读过）、`FILE_CHANGED`（读后又被改动）、`FS_NOT_FOUND`（文件不存在）。
 */
data class FileVersion(
    val size: Long,
    val modifiedAt: Long,
    val sha256: String
) {
    fun summary(): String = "size=$size, mtime=$modifiedAt, sha256=${sha256.take(12)}"

    companion object {
        private const val HASH_LIMIT_BYTES = 16L * 1024 * 1024

        fun of(file: File): FileVersion? {
            if (!file.isFile) return null
            val size = file.length()
            val modifiedAt = file.lastModified()
            val sha256 = if (size <= HASH_LIMIT_BYTES) {
                runCatching {
                    MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
                }.getOrDefault("")
            } else {
                ""
            }
            return FileVersion(size, modifiedAt, sha256)
        }
    }
}

/** 会话级已读版本表；缺记录 = 未读。 */
class FileObservationRegistry {

    private val observations = ConcurrentHashMap<String, ConcurrentHashMap<String, FileVersion>>()

    fun observe(sessionKey: String, path: String, version: FileVersion) {
        observations.getOrPut(sessionKey) { ConcurrentHashMap() }[normalize(path)] = version
    }

    fun observedVersion(sessionKey: String, path: String): FileVersion? =
        observations[sessionKey]?.get(normalize(path))

    fun clear(sessionKey: String) {
        observations.remove(sessionKey)
    }

    private fun normalize(path: String): String =
        runCatching { File(path).canonicalPath }.getOrDefault(path)

    companion object {
        /** 工具实例为进程单例，会话维度用 ToolContext.sessionId 区分。 */
        val shared = FileObservationRegistry()
    }
}

/** 编辑匹配结果：来源区间（原始内容下标，含 CRLF）与命中层级。 */
data class TextMatch(
    val start: Int,
    val end: Int,
    val tier: MatchTier
)

enum class MatchTier {
    EXACT,
    NORMALIZED,
    LINE_TRIM_END
}

object FileEditMatcher {

    /** 引号/破折号/空格变体归一（opencode `normalizeForMatch`，替换均为 1:1，下标可直接对应）。 */
    fun normalizeForMatch(value: String): String = value
        .replace('\u2018', '\'').replace('\u2019', '\'')
        .replace('\u201A', '\'').replace('\u201B', '\'')
        .replace('\u201C', '"').replace('\u201D', '"')
        .replace('\u201E', '"').replace('\u201F', '"')
        .replace('\u2010', '-').replace('\u2011', '-')
        .replace('\u2012', '-').replace('\u2013', '-')
        .replace('\u2014', '-').replace('\u2015', '-')
        .replace('\u2212', '-')
        .replace('\u00A0', ' ')
        .replace('\u2002', ' ').replace('\u2003', ' ')
        .replace('\u2004', ' ').replace('\u2005', ' ')
        .replace('\u2006', ' ').replace('\u2007', ' ')
        .replace('\u2008', ' ').replace('\u2009', ' ')
        .replace('\u200A', ' ')
        .replace('\u202F', ' ').replace('\u205F', ' ')
        .replace('\u3000', ' ')

    /** 文件主导行尾；无换行时回退 LF。 */
    fun dominantLineEnding(content: String): String {
        var crlf = 0
        var lf = 0
        var i = 0
        while (i < content.length) {
            if (content[i] == '\n') {
                if (i > 0 && content[i - 1] == '\r') crlf++ else lf++
            }
            i++
        }
        return if (crlf > lf) "\r\n" else "\n"
    }

    /** 在 LF 视图中查找全部命中，返回映射回原始内容的区间。 */
    fun findAll(content: String, oldText: String): List<TextMatch> {
        val view = content.replace("\r\n", "\n")
        val search = oldText.replace("\r\n", "\n")
        if (search.isEmpty()) return emptyList()
        val crlfViewPositions = crlfViewPositions(content)
        fun map(start: Int, end: Int, tier: MatchTier) = TextMatch(
            start = start + countBefore(crlfViewPositions, start),
            end = end + countBefore(crlfViewPositions, end),
            tier = tier
        )

        // 1) 精确
        exactOccurrences(view, search).takeIf { it.isNotEmpty() }?.let { ranges ->
            return ranges.map { map(it.first, it.second, MatchTier.EXACT) }
        }
        // 2) 归一化（引号/破折号/不间断空格）
        exactOccurrences(normalizeForMatch(view), normalizeForMatch(search)).takeIf { it.isNotEmpty() }?.let { ranges ->
            return ranges.map { map(it.first, it.second, MatchTier.NORMALIZED) }
        }
        // 3) 逐行 trimEnd
        return lineTrimEndMatches(view, search).map { map(it.first, it.second, MatchTier.LINE_TRIM_END) }
    }

    /** 每个 CRLF 中 `\n` 在 LF 视图中的下标。 */
    private fun crlfViewPositions(content: String): IntArray {
        val positions = mutableListOf<Int>()
        var crlfCount = 0
        var i = 0
        while (i < content.length - 1) {
            if (content[i] == '\r' && content[i + 1] == '\n') {
                positions.add(i - crlfCount)
                crlfCount++
                i += 2
            } else {
                i++
            }
        }
        return positions.toIntArray()
    }

    /** 严格小于 offset 的位置数（opencode `countBefore`）。 */
    private fun countBefore(sorted: IntArray, offset: Int): Int {
        var low = 0
        var high = sorted.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (sorted[middle] < offset) low = middle + 1 else high = middle
        }
        return low
    }

    private fun exactOccurrences(haystack: String, needle: String): List<Pair<Int, Int>> {
        val result = mutableListOf<Pair<Int, Int>>()
        var offset = 0
        while (offset <= haystack.length - needle.length) {
            val index = haystack.indexOf(needle, offset)
            if (index < 0) break
            result.add(index to index + needle.length)
            offset = index + needle.length
        }
        return result
    }

    /** 逐行 trimEnd 匹配（对应 opencode `findLineOccurrences`）。 */
    private fun lineTrimEndMatches(view: String, search: String): List<Pair<Int, Int>> {
        val trailingNewline = search.endsWith("\n")
        val expected = search.split("\n").let { if (trailingNewline) it.dropLast(1) else it }
        if (expected.isEmpty()) return emptyList()

        data class Line(val start: Int, val end: Int, val text: String, val contentEnd: Int, val hasNewline: Boolean)

        val lines = mutableListOf<Line>()
        var index = 0
        while (index < view.length) {
            val newline = view.indexOf('\n', index)
            val end = if (newline < 0) view.length else newline + 1
            val raw = view.substring(index, if (newline < 0) view.length else newline)
            val text = raw.removeSuffix("\r")
            val contentEnd = index + text.length
            lines.add(Line(index, end, text, contentEnd, newline >= 0))
            index = end
        }

        val candidates = mutableListOf<Pair<Int, Int>>()
        for (startIndex in lines.indices) {
            val window = lines.drop(startIndex).take(expected.size)
            if (window.size != expected.size) break
            val matched = window.withIndex().all { (offset, line) ->
                normalizeForMatch(line.text.trimEnd()) == normalizeForMatch(expected[offset].trimEnd())
            }
            if (!matched) continue
            val last = window.last()
            if (trailingNewline && !last.hasNewline) continue
            candidates.add(window.first().start to if (trailingNewline) last.end else last.contentEnd)
        }
        // 与 opencode 一致：去除重叠候选
        val result = mutableListOf<Pair<Int, Int>>()
        for (candidate in candidates) {
            if (result.any { it.second > candidate.first && it.first < candidate.second }) continue
            result.add(candidate)
        }
        return result
    }
}

/** 编辑替换结果：新内容、命中信息与可复算的增删行数。 */
data class EditOutcome(
    val content: String,
    val matchCount: Int,
    val replaced: Int,
    val fromLine: Int,
    val oldLineCount: Int,
    val newLineCount: Int,
    val tier: MatchTier,
    val matchedText: String,
    val appliedText: String
) {
    val added: Int get() = newLineCount
    val deleted: Int get() = oldLineCount
}

object FileEditEngine {

    /**
     * 应用一次编辑：只替换第一处命中（与项目现有 edit_file 契约一致），
     * 替换文本按文件主导行尾写回，未触及区域（含 BOM 与原有 CRLF）保持原字节。
     */
    fun apply(content: String, oldText: String, newText: String): EditOutcome? {
        val matches = FileEditMatcher.findAll(content, oldText)
        if (matches.isEmpty()) return null
        val match = matches.first()
        val ending = FileEditMatcher.dominantLineEnding(content)
        val replacement = newText.replace("\r\n", "\n").let {
            if (ending == "\r\n") it.replace("\n", "\r\n") else it
        }
        val replacedContent = content.substring(0, match.start) + replacement + content.substring(match.end)
        val before = content.substring(0, match.start)
        val fromLine = before.count { it == '\n' } + 1
        val oldLineCount = content.substring(match.start, match.end).replace("\r\n", "\n").split("\n").size
        val newLineCount = newText.replace("\r\n", "\n").split("\n").size
        return EditOutcome(
            content = replacedContent,
            matchCount = matches.size,
            replaced = 1,
            fromLine = fromLine,
            oldLineCount = oldLineCount,
            newLineCount = newLineCount,
            tier = match.tier,
            matchedText = content.substring(match.start, match.end).replace("\r\n", "\n"),
            appliedText = newText.replace("\r\n", "\n")
        )
    }
}
