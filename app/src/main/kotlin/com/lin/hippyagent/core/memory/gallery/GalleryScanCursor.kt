package com.lin.hippyagent.core.memory.gallery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 相册增量扫描游标：记录「已处理到哪一张」的高水位。
 *
 * 与 refs/X-OmniClaw 的 `AlbumScanCursor` 同形（(修改时间秒, mediaId) 二元组），
 * 但本项目采用升序扫描 + 高水位语义（见 [GalleryImageSource.queryAfter]），
 * 因此中断后从游标之后继续即可，不会重复处理已处理图片。
 */
data class GalleryScanCursor(
    val lastModifiedSec: Long = 0L,
    val lastMediaId: Long = 0L
) {
    fun encode(): String = "$lastModifiedSec:$lastMediaId"

    companion object {
        val EMPTY = GalleryScanCursor()

        fun decode(raw: String?): GalleryScanCursor {
            val parts = raw?.trim()?.split(':') ?: return EMPTY
            if (parts.size != 2) return EMPTY
            val modified = parts[0].toLongOrNull() ?: return EMPTY
            val mediaId = parts[1].toLongOrNull() ?: return EMPTY
            return GalleryScanCursor(modified, mediaId)
        }
    }
}

/** 游标存储：每处理一张图片就保存一次，实现断点续传。 */
interface GalleryScanCursorStore {
    suspend fun load(): GalleryScanCursor
    suspend fun save(cursor: GalleryScanCursor)
}

class InMemoryGalleryScanCursorStore(
    initial: GalleryScanCursor = GalleryScanCursor.EMPTY
) : GalleryScanCursorStore {
    private var cursor: GalleryScanCursor = initial

    override suspend fun load(): GalleryScanCursor = cursor

    override suspend fun save(cursor: GalleryScanCursor) {
        this.cursor = cursor
    }
}

/** 文件游标存储（工作区级），原子替换写入，避免中断留下半行。 */
class FileGalleryScanCursorStore(private val file: File) : GalleryScanCursorStore {

    override suspend fun load(): GalleryScanCursor = withContext(Dispatchers.IO) {
        try {
            if (!file.exists()) return@withContext GalleryScanCursor.EMPTY
            GalleryScanCursor.decode(file.readText())
        } catch (e: Exception) {
            Timber.w(e, "Failed to read gallery scan cursor")
            GalleryScanCursor.EMPTY
        }
    }

    override suspend fun save(cursor: GalleryScanCursor) {
        withContext(Dispatchers.IO) {
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(cursor.encode())
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (e: Exception) {
                Timber.w(e, "Failed to persist gallery scan cursor")
            }
        }
    }
}
