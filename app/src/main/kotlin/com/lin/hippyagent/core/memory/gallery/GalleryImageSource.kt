package com.lin.hippyagent.core.memory.gallery

/**
 * 相册图片数据源（可在单测中用假实现替换 MediaStore）。
 */
interface GalleryImageSource {
    /**
     * 返回游标之后尚未处理的图片，按 `(modifiedSec, mediaId)` **升序**，最多 [limit] 张。
     *
     * 升序 + 高水位游标是本项目的取舍（refs/X-OmniClaw 用 DESC 优先最新图）：
     * 断点续传语义更直观——游标即「已处理边界」，中断后从边界之后继续，
     * 不会因为新图插入而跳过或重复处理旧图。
     */
    suspend fun queryAfter(cursor: GalleryScanCursor, limit: Int): List<GalleryImageItem>
}

data class GalleryImageItem(
    val mediaId: Long,
    val fileName: String,
    val bucketName: String?,
    val mimeType: String?,
    val modifiedSec: Long,
    val sizeBytes: Long? = null,
    val width: Int? = null,
    val height: Int? = null
)
