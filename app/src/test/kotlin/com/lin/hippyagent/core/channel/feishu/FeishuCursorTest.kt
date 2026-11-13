package com.lin.hippyagent.core.channel.feishu

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 飞书轮询游标回归：乱序返回不重复推送，水位线以下的历史消息不补发。
 */
class FeishuCursorTest {

    private fun item(id: String, createTime: Long) =
        FeishuMessageItem(message_id = id, chat_id = "c1", create_time = createTime.toString())

    @Test
    fun `乱序返回时按时间升序且不重复`() {
        val items = listOf(item("c", 3000), item("a", 1000), item("b", 2000))
        val fresh = selectNewMessages(items, watermarkMs = 0, seen = emptySet())
        assertEquals(listOf("a", "b", "c"), fresh.map { it.message_id })
    }

    @Test
    fun `已处理过的 message_id 不再返回`() {
        val items = listOf(item("a", 1000), item("b", 2000))
        val fresh = selectNewMessages(items, watermarkMs = 0, seen = setOf("a"))
        assertEquals(listOf("b"), fresh.map { it.message_id })
    }

    @Test
    fun `低于水位线的历史消息不返回`() {
        val items = listOf(item("old", 1000), item("new", 5000))
        val fresh = selectNewMessages(items, watermarkMs = 3000, seen = emptySet())
        assertEquals(listOf("new"), fresh.map { it.message_id })
    }

    @Test
    fun `空 message_id 被忽略`() {
        val items = listOf(item("", 5000), item("ok", 5001))
        val fresh = selectNewMessages(items, watermarkMs = 0, seen = emptySet())
        assertEquals(listOf("ok"), fresh.map { it.message_id })
    }

    @Test
    fun `同一批返回的重复 message_id 只推送一次`() {
        val items = listOf(item("a", 1000), item("a", 1000), item("b", 2000))
        val fresh = selectNewMessages(items, watermarkMs = 0, seen = emptySet())
        assertEquals(listOf("a", "b"), fresh.map { it.message_id })
    }
}
