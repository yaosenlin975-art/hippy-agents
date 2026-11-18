---
id: ee5c28d8-d667-49f3-97d8-c7f78399db11
slug: channel-dedup-key-and-poll-cursor-pattern
title: "通道消息去重键选型与轮询游标双保险（watermark+有界 seen 集）"
revision: 1
scope: workspace
workspace_id: 3ec7cd0d-97e4-4693-982e-e7d5575c4c58
status: active
domain: infra
category: solved
landed: landed
sources:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/channel/WeixinChannel.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/channel/WeixinChannel.kt
    captured_at: 1795019149078
    content_hash: 2271b89dd412b066e51f179f09bb54268f31628ba8974f12a35e54bce5796110
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/channel/feishu/FeishuChannel.kt"
    source_type: file
    locator: app/src/main/kotlin/com/lin/hippyagent/core/channel/feishu/FeishuChannel.kt
    captured_at: 1795019149078
    content_hash: a854ba3e123ec0f4aa6f29d8b3a4944ae72a849e755ca137dcb1ecb51a0b81cb
evidence:
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/channel/WeixinChannel.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/channel/WeixinChannel.kt:174-186,268-283,358-375"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/channel/feishu/FeishuChannel.kt"
    locator: "app/src/main/kotlin/com/lin/hippyagent/core/channel/feishu/FeishuChannel.kt:38-46,99-154,173-191"
  - source_id: "file:app/src/main/kotlin/com/lin/hippyagent/core/channel/WeixinChannel.kt"
    locator: "cmd:gradlew :app:testDebugUnitTest --tests com.lin.hippyagent.core.channel.* -> 13/13 failures=0"
content_hash: 23e40be34498b115068073001a55e5aa5e14cb7fe5c1c01e5dd1bcefbcee2823
expires_at: null
created_at: 1795019149706
updated_at: 1795019149706
created_by: swing-w3
updated_by: swing-w3
change_note: ""
---

## 结论

- 通道消息去重键必须按消息粒度取「平台消息 id」（微信 ilink=msg_id）；会话级字段（context_token 等）同时充当回复令牌时绝不能兼作去重键——同用户第二条消息起会被整批误杀。id 缺失的退化键用 from_user_id+create_time 直拼即可（毫秒级字段，同键命中即为应丢弃的重放），不必掺文本哈希。
- 通道发送结果必须校验业务码：HTTP 200 ≠ 发送成功，平台 ret!=0/errcode 要抛错让 runCatching 落 Result.failure 并保留错误码（requireWeixinSendAccepted 模式）；只 Timber.w 后照常 emit = 下游误判已送达。
- 拉模式轮询游标用双保险而非单一 lastMessageId 比较：① create_time 水位线（单调不减，首轮以本次启动时刻初始化→不补发历史）② 有界已处理 message_id 集合（LinkedHashSet 上限 200，插入后按序淘汰最旧→兜住乱序/回绕）。过滤逻辑抽 selectNewMessages(items, watermark, seen) 纯函数（过滤已见与低水位、distinctBy id、按时间升序），JVM 直测无需 mock 网络。
- 新通道接入清单：去重键选型（消息级 id）+ 发送业务码校验 + 水位线/seen 双保险 + 三个决策点各抽纯函数。

## 验证

`./gradlew :app:testDebugUnitTest --tests 'com.lin.hippyagent.core.channel.*'`：WeixinDedupTest 4/4、WeixinSendFailureTest 3/3（反射注入 mock ILinkClient）、FeishuCursorTest 5/5，合计 failures=0。真实平台联调未做（需外部凭据，验收以单测为准）。
