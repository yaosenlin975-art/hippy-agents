package com.lin.hippyagent.core.memory.gallery

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/**
 * 卡 800e07da：相册图片记忆提炼（视觉摘要 / 隐私脱敏 / 增量游标断点续传）。
 */
class GalleryImageMemoryTest {

    private fun item(id: Long, modified: Long, name: String = "IMG_$id.jpg") = GalleryImageItem(
        mediaId = id,
        fileName = name,
        bucketName = "Camera",
        mimeType = "image/jpeg",
        modifiedSec = modified
    )

    private class FakeSource(private val all: List<GalleryImageItem>) : GalleryImageSource {
        var queryCount = 0
        var lastCursor: GalleryScanCursor? = null

        override suspend fun queryAfter(cursor: GalleryScanCursor, limit: Int): List<GalleryImageItem> {
            queryCount++
            lastCursor = cursor
            return all
                .filter {
                    it.modifiedSec > cursor.lastModifiedSec ||
                        (it.modifiedSec == cursor.lastModifiedSec && it.mediaId > cursor.lastMediaId)
                }
                .sortedWith(compareBy({ it.modifiedSec }, { it.mediaId }))
                .take(limit)
        }
    }

    private class RecordingWriter(private val failOnCall: Int? = null) : GalleryMemoryWriter {
        val entries = mutableListOf<GalleryMemoryEntry>()
        var calls = 0

        override suspend fun append(entry: GalleryMemoryEntry) {
            calls++
            if (failOnCall != null && calls == failOnCall) {
                throw IOException("simulated interruption")
            }
            entries += entry
        }
    }

    private fun workflow(
        source: GalleryImageSource,
        writer: GalleryMemoryWriter,
        cursorStore: GalleryScanCursorStore,
        settings: GalleryMemorySettings = GalleryMemorySettings(),
        summarizer: ImageMemorySummarizer = ImageMemorySummarizer()
    ) = GalleryMemoryWorkflow(source, summarizer, writer, cursorStore, settings)

    @Test
    fun `增量游标只处理新增图片`() = runTest {
        val source = FakeSource(listOf(item(1, 100), item(2, 200), item(3, 300)))
        val writer = RecordingWriter()
        val cursorStore = InMemoryGalleryScanCursorStore()
        val workflow = workflow(source, writer, cursorStore)

        val first = workflow.sync(maxImages = 2)
        assertEquals(2, first.written)
        assertEquals(listOf(1L, 2L), writer.entries.map { it.mediaId })

        val second = workflow.sync(maxImages = 10)
        assertEquals(1, second.written)
        assertEquals(listOf(1L, 2L, 3L), writer.entries.map { it.mediaId })

        val third = workflow.sync(maxImages = 10)
        assertEquals(0, third.written)
        assertEquals(listOf(1L, 2L, 3L), writer.entries.map { it.mediaId })
        assertEquals(GalleryScanCursor(300, 3), cursorStore.load())
    }

    @Test
    fun `中途中断后重跑不重复处理已处理图片`() = runTest {
        val source = FakeSource(listOf(item(1, 100), item(2, 200), item(3, 300), item(4, 400)))
        val cursorStore = InMemoryGalleryScanCursorStore()
        val firstWriter = RecordingWriter(failOnCall = 2)

        try {
            workflow(source, firstWriter, cursorStore).sync(maxImages = 10)
            fail("应当模拟出中断")
        } catch (expected: IOException) {
            // 第二张写入失败：第一张已入库并推进游标，断点停在 (100, 1)。
        }
        assertEquals(listOf(1L), firstWriter.entries.map { it.mediaId })
        assertEquals(GalleryScanCursor(100, 1), cursorStore.load())

        val resumedWriter = RecordingWriter()
        val resumed = workflow(source, resumedWriter, cursorStore).sync(maxImages = 10)

        // 续跑只处理未完成的 2、3、4，已处理的 1 不重复。
        assertEquals(listOf(2L, 3L, 4L), resumedWriter.entries.map { it.mediaId })
        assertEquals(3, resumed.written)
        assertEquals(listOf(1L, 2L, 3L, 4L), (firstWriter.entries + resumedWriter.entries).map { it.mediaId })
        assertEquals(GalleryScanCursor(400, 4), cursorStore.load())
    }

    @Test
    fun `开关关闭不扫描不写入且游标不动`() = runTest {
        val source = FakeSource(listOf(item(1, 100)))
        val writer = RecordingWriter()
        val cursorStore = InMemoryGalleryScanCursorStore(GalleryScanCursor(50, 0))

        val report = workflow(
            source = source,
            writer = writer,
            cursorStore = cursorStore,
            settings = GalleryMemorySettings(enabled = false)
        ).sync(maxImages = 10)

        assertFalse(report.enabled)
        assertEquals(0, source.queryCount)
        assertTrue(writer.entries.isEmpty())
        assertEquals(GalleryScanCursor(50, 0), cursorStore.load())
    }

    @Test
    fun `证件类字段命中后摘要降级为安全元信息`() = runTest {
        val summarizer = ImageMemorySummarizer(
            captioner = VisionCaptioner {
                VisionCaption(
                    summary = "一张身份证照片，号码 110101199003077777，姓名为张三",
                    extractedText = "110101199003077777"
                )
            }
        )

        val entry = summarizer.summarize(item(1, 100))

        assertEquals(ImageSensitivity.HIGH, entry.sensitivity)
        assertFalse(entry.summary.contains("110101199003077777"))
        assertEquals("fallback", entry.summarySource)
        assertTrue(entry.redactions.contains(RedactionKind.ID_CARD))
    }

    @Test
    fun `文本类字段逐项脱敏并保留其余描述`() = runTest {
        val summarizer = ImageMemorySummarizer(
            captioner = VisionCaptioner {
                VisionCaption(summary = "快递面单：手机号 13800138000，邮箱 a.b@example.com，订单号：SF1234567890")
            }
        )

        val entry = summarizer.summarize(item(1, 100))

        assertEquals(ImageSensitivity.MEDIUM, entry.sensitivity)
        assertFalse(entry.summary.contains("13800138000"))
        assertFalse(entry.summary.contains("a.b@example.com"))
        assertFalse(entry.summary.contains("SF1234567890"))
        assertTrue(entry.summary.contains("[手机号已脱敏]"))
        assertTrue(entry.summary.contains("[邮箱已脱敏]"))
        assertTrue(entry.summary.contains("[订单号已脱敏]"))
        assertTrue(entry.summary.startsWith("快递面单"))
        assertEquals("vision", entry.summarySource)
    }

    @Test
    fun `人脸策略丢弃人名并降级为中敏感`() = runTest {
        val summarizer = ImageMemorySummarizer(
            captioner = VisionCaptioner {
                VisionCaption(
                    summary = "张三和李四在海边合影，两个人都在笑",
                    containsFace = true,
                    personNames = listOf("张三", "李四")
                )
            }
        )

        val entry = summarizer.summarize(item(1, 100))

        assertEquals(ImageSensitivity.MEDIUM, entry.sensitivity)
        assertFalse(entry.summary.contains("张三"))
        assertFalse(entry.summary.contains("李四"))
        assertTrue(entry.summary.contains("[人物已脱敏]"))
        assertTrue(entry.summary.contains("海边合影"))
        assertTrue(entry.redactions.contains(RedactionKind.PERSON_NAME))
    }

    @Test
    fun `VLM 不可用时降级为元信息摘要且不丢条目`() = runTest {
        val summarizer = ImageMemorySummarizer(
            captioner = VisionCaptioner { throw IllegalStateException("no model") }
        )

        val entry = summarizer.summarize(item(7, 100, name = "IMG_0007.jpg"))

        assertEquals("fallback", entry.summarySource)
        assertEquals(ImageSensitivity.LOW, entry.sensitivity)
        assertTrue(entry.summary.contains("IMG_0007.jpg"))
        assertEquals(7L, entry.mediaId)
    }

    @Test
    fun `VLM 可用时使用视觉摘要`() = runTest {
        val summarizer = ImageMemorySummarizer(
            captioner = VisionCaptioner { VisionCaption(summary = "海边日落，画面无人") }
        )

        val entry = summarizer.summarize(item(1, 100))

        assertEquals("vision", entry.summarySource)
        assertEquals(ImageSensitivity.LOW, entry.sensitivity)
        assertEquals("海边日落，画面无人", entry.summary)
    }
}
