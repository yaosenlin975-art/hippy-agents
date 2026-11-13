package com.lin.hippyagent.core.channel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * 微信通道回归：去重键必须按消息粒度，发送失败必须向上返回失败。
 */
class WeixinDedupTest {

    @Test
    fun `同一用户不同 msg_id 不会因共用 context_token 被去重`() {
        val first = JSONObject()
            .put("from_user_id", "u1")
            .put("msg_id", "m1")
            .put("context_token", "same_ctx")
        val second = JSONObject()
            .put("from_user_id", "u1")
            .put("msg_id", "m2")
            .put("context_token", "same_ctx")

        assertEquals("m1", weixinDedupKey(first))
        assertNotEquals(weixinDedupKey(first), weixinDedupKey(second))
    }

    @Test
    fun `缺少 msg_id 时退化为用户加时间戳且稳定`() {
        val msg = JSONObject()
            .put("from_user_id", "u9")
            .put("create_time", 1720000000000L)
            .put("context_token", "ctx")
        assertEquals("u9_1720000000000", weixinDedupKey(msg))
        assertEquals(weixinDedupKey(msg), weixinDedupKey(msg))
    }

    @Test
    fun `平台返回非零 ret 时抛异常`() {
        val resp = JSONObject().put("ret", 1001).put("errcode", 40001)
        val error = assertThrows(RuntimeException::class.java) { requireWeixinSendAccepted(resp) }
        assertEquals(true, error.message!!.contains("ret=1001"))
    }

    @Test
    fun `平台返回 ret=0 时不抛异常`() {
        requireWeixinSendAccepted(JSONObject().put("ret", 0))
    }
}
