package com.lin.hippyagent.core.memory.gallery

import timber.log.Timber
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 视觉摘要器抽象：由调用方注入真正的 VLM 实现（可离线替换为假实现）。
 */
fun interface VisionCaptioner {
    suspend fun caption(item: GalleryImageItem): VisionCaption?
}

/**
 * VLM 输出。只保留场景描述与必要标注：
 * 身份类字段（姓名）单独给出，便于入库前按人脸策略整体丢弃。
 */
data class VisionCaption(
    val summary: String,
    val extractedText: String = "",
    val containsFace: Boolean = false,
    val personNames: List<String> = emptyList()
)

/** 入库的一条图片记忆（已脱敏）。 */
data class GalleryMemoryEntry(
    val mediaId: Long,
    val fileName: String,
    val bucketName: String?,
    val mimeType: String?,
    val timestampSec: Long,
    val summary: String,
    /** `vision`（视觉摘要）或 `fallback`（VLM 不可用/高敏感降级）。 */
    val summarySource: String,
    val sensitivity: ImageSensitivity,
    val redactions: List<RedactionKind>
)

/**
 * 图片记忆摘要器：优先用 VLM 视觉摘要，失败/不可用时降级为元信息摘要，条目一律不丢。
 */
class ImageMemorySummarizer(
    private val captioner: VisionCaptioner? = null,
    private val privacyFilter: ImageMemoryPrivacyFilter = ImageMemoryPrivacyFilter()
) {

    suspend fun summarize(item: GalleryImageItem): GalleryMemoryEntry {
        val fallback = fallbackSummary(item)
        val caption = try {
            captioner?.caption(item)
        } catch (e: Exception) {
            Timber.w(e, "Vision captioner failed, falling back to metadata summary")
            null
        }
        val sanitized = privacyFilter.buildSafeSummary(item, fallback, caption)
        val visionUsable = caption != null &&
            caption.summary.isNotBlank() &&
            sanitized.sensitivity != ImageSensitivity.HIGH
        return GalleryMemoryEntry(
            mediaId = item.mediaId,
            fileName = item.fileName,
            bucketName = item.bucketName,
            mimeType = item.mimeType,
            timestampSec = item.modifiedSec,
            summary = sanitized.summary,
            summarySource = if (visionUsable) "vision" else "fallback",
            sensitivity = sanitized.sensitivity,
            redactions = sanitized.redactions
        )
    }

    private fun fallbackSummary(item: GalleryImageItem): String {
        val bucket = item.bucketName?.takeIf { it.isNotBlank() } ?: "未知相册"
        val time = runCatching {
            Instant.ofEpochSecond(item.modifiedSec)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        }.getOrDefault(item.modifiedSec.toString())
        val mime = item.mimeType?.takeIf { it.isNotBlank() } ?: "图片"
        return "相册「$bucket」中的图片 ${item.fileName}，拍摄于 $time，格式 $mime"
    }
}
