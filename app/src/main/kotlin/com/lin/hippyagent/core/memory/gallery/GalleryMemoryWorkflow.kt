package com.lin.hippyagent.core.memory.gallery

import timber.log.Timber
import java.io.File

/**
 * 相册记忆开关。关闭后不扫描、不写入记忆、不推进游标（下次开启从原断点继续）。
 */
data class GalleryMemorySettings(
    val enabled: Boolean = true
) {
    companion object {
        /**
         * 隐私提示文案（关闭开关/首次开启时展示给用户）。
         * 暂放在核心层常量，避免与 i18n 会话在该轮同时改 values 目录下的 strings 资源。
         */
        const val PRIVACY_NOTICE =
            "相册记忆只保存图片的简要描述：证件号、银行卡号、手机号、邮箱、订单号、验证码会被脱敏，" +
                "不保存人名与 OCR 原文。关闭开关后不会扫描或写入任何图片。"
    }
}

/** 设置持久化（工作区级）。 */
interface GalleryMemorySettingsStore {
    suspend fun load(): GalleryMemorySettings
    suspend fun save(settings: GalleryMemorySettings)
}

class InMemoryGalleryMemorySettingsStore(
    private var settings: GalleryMemorySettings = GalleryMemorySettings()
) : GalleryMemorySettingsStore {
    override suspend fun load(): GalleryMemorySettings = settings
    override suspend fun save(settings: GalleryMemorySettings) {
        this.settings = settings
    }
}

class FileGalleryMemorySettingsStore(private val file: File) : GalleryMemorySettingsStore {
    override suspend fun load(): GalleryMemorySettings {
        return try {
            if (!file.exists()) return GalleryMemorySettings()
            GalleryMemorySettings(enabled = file.readText().trim().toBoolean())
        } catch (e: Exception) {
            Timber.w(e, "Failed to read gallery memory settings")
            GalleryMemorySettings()
        }
    }

    override suspend fun save(settings: GalleryMemorySettings) {
        try {
            file.parentFile?.mkdirs()
            file.writeText(settings.enabled.toString())
        } catch (e: Exception) {
            Timber.w(e, "Failed to persist gallery memory settings")
        }
    }
}

/** 记忆写入端（生产实现见 [GalleryMemoryStore]）。 */
interface GalleryMemoryWriter {
    suspend fun append(entry: GalleryMemoryEntry)
}

data class GalleryMemorySyncReport(
    val enabled: Boolean,
    val inspected: Int,
    val written: Int,
    val entries: List<GalleryMemoryEntry>,
    val cursor: GalleryScanCursor
)

/**
 * 相册记忆提炼流程：增量扫描 → 视觉摘要/脱敏 → 写入记忆 → 逐张推进游标。
 *
 * 断点续传：每处理成功一张就保存游标；中途失败/取消时，已写入的条目不会重复处理，
 * 下次运行从最后一张成功处理的图片之后继续（见 [GalleryScanCursorStore]）。
 */
class GalleryMemoryWorkflow(
    private val source: GalleryImageSource,
    private val summarizer: ImageMemorySummarizer,
    private val writer: GalleryMemoryWriter,
    private val cursorStore: GalleryScanCursorStore,
    private val settings: GalleryMemorySettings = GalleryMemorySettings()
) {

    suspend fun sync(maxImages: Int = 10): GalleryMemorySyncReport {
        val startCursor = cursorStore.load()
        if (!settings.enabled) {
            return GalleryMemorySyncReport(
                enabled = false,
                inspected = 0,
                written = 0,
                entries = emptyList(),
                cursor = startCursor
            )
        }
        if (maxImages <= 0) {
            return GalleryMemorySyncReport(true, 0, 0, emptyList(), startCursor)
        }

        val batch = source.queryAfter(startCursor, maxImages)
        val written = mutableListOf<GalleryMemoryEntry>()
        var cursor = startCursor
        for (item in batch) {
            val entry = summarizer.summarize(item)
            writer.append(entry)
            // 先写记忆、后推游标：记忆写失败时游标不动，下次会重试同一张，不会漏图。
            cursor = GalleryScanCursor(item.modifiedSec, item.mediaId)
            cursorStore.save(cursor)
            written += entry
        }
        return GalleryMemorySyncReport(
            enabled = true,
            inspected = batch.size,
            written = written.size,
            entries = written,
            cursor = cursor
        )
    }
}
