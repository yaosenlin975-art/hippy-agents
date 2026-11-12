package com.lin.hippyagent.core.memory.gallery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.time.Instant

/**
 * 图片记忆的本地存储（工作区级 `IMAGE-MEMORY.md`）。
 *
 * 只追加已脱敏的 [GalleryMemoryEntry]：条目由 [GalleryMemoryWorkflow] 逐张写入，
 * 因此这里按行追加而不是整表重写，中断不会丢已写入的记忆。
 */
class GalleryMemoryStore(workspaceDir: File) : GalleryMemoryWriter {

    private val memoryFile = File(workspaceDir, "IMAGE-MEMORY.md")
    private val writeMutex = Mutex()

    override suspend fun append(entry: GalleryMemoryEntry) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            try {
                if (!memoryFile.exists()) {
                    memoryFile.parentFile?.mkdirs()
                    memoryFile.writeText(
                        buildString {
                            appendLine("# 图片记忆")
                            appendLine()
                            appendLine(TABLE_HEADER)
                            appendLine(TABLE_SEPARATOR)
                        }
                    )
                }
                memoryFile.appendText(formatRow(entry))
            } catch (e: Exception) {
                Timber.w(e, "GalleryMemoryStore: append failed")
                throw e
            }
        }
    }

    suspend fun searchByKeyword(keyword: String): List<GalleryMemoryScanner.ImageEntry> {
        if (!memoryFile.exists()) return emptyList()
        return memoryFile.readLines()
            .filter { it.contains(keyword, ignoreCase = true) && it.trimStart().startsWith("|") }
            .mapNotNull(::parseRow)
    }

    suspend fun getRecentEntries(limit: Int): List<GalleryMemoryScanner.ImageEntry> {
        if (!memoryFile.exists()) return emptyList()
        return memoryFile.readLines()
            .filter { it.trimStart().startsWith("|") && !it.contains("---") }
            .asReversed()
            .take(limit)
            .mapNotNull(::parseRow)
    }

    private fun formatRow(entry: GalleryMemoryEntry): String {
        val time = runCatching {
            Instant.ofEpochSecond(entry.timestampSec).toString()
        }.getOrDefault(entry.timestampSec.toString())
        return "| ${escape(entry.fileName)} | $time | ${escape(entry.bucketName.orEmpty())} | " +
            "${escape(entry.mimeType.orEmpty())} | ${entry.sensitivity} | ${escape(entry.summary)} |\n"
    }

    /**
     * 兼容旧版 4 列表格（文件名/时间/相册/类型）：按列数区分，新版 6 列含敏感度与摘要。
     */
    private fun parseRow(line: String): GalleryMemoryScanner.ImageEntry? {
        val parts = line.split("|").map { it.trim() }
        return when {
            parts.size >= 8 -> GalleryMemoryScanner.ImageEntry(
                fileName = parts[1],
                dateTaken = parseInstant(parts[2]),
                bucketName = parts[3],
                mimeType = parts[4],
                summary = parts[6]
            )
            parts.size >= 6 -> GalleryMemoryScanner.ImageEntry(
                fileName = parts[1],
                dateTaken = parseInstant(parts[2]),
                bucketName = parts[3],
                mimeType = parts[4],
                summary = parts[1]
            )
            else -> null
        }
    }

    private fun parseInstant(raw: String): Instant =
        runCatching { Instant.parse(raw) }.getOrDefault(Instant.now())

    private fun escape(value: String): String =
        value.replace("|", "／").replace("\n", " ").replace("\r", " ")

    private companion object {
        const val TABLE_HEADER = "| 文件名 | 时间 | 相册 | 类型 | 敏感度 | 摘要 |"
        const val TABLE_SEPARATOR = "|--------|------|------|------|--------|------|"
    }
}
