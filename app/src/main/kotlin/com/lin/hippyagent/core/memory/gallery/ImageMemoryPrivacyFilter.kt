package com.lin.hippyagent.core.memory.gallery

/**
 * 图片记忆敏感度：决定条目如何入库。
 */
enum class ImageSensitivity {
    /** 无敏感字段，摘要可原样入库。 */
    LOW,

    /** 含文本类个人字段或人脸，字段已脱敏，摘要可入库。 */
    MEDIUM,

    /** 含证件类高敏感字段，原摘要作废，仅保留安全元信息。 */
    HIGH
}

/** 命中的脱敏类别（用于入库记录与调试）。 */
enum class RedactionKind {
    ID_CARD,
    PASSPORT,
    BANK_CARD,
    PHONE,
    EMAIL,
    ORDER_NO,
    VERIFICATION_CODE,

    /** 人脸策略：模型给出的姓名/身份字段不落库。 */
    PERSON_NAME
}

data class SanitizedText(
    val text: String,
    val redactions: List<RedactionKind>,
    val sensitivity: ImageSensitivity
)

data class SanitizedSummary(
    val summary: String,
    val sensitivity: ImageSensitivity,
    val redactions: List<RedactionKind>,
    val facePolicyApplied: Boolean
)

/**
 * 图片记忆隐私脱敏：在写入长期记忆前统一处理视觉摘要 / OCR 文本。
 *
 * 三类字段的策略（本项目契约，优先于 refs/X-OmniClaw 的实现细节）：
 *
 * 1. **证件类（HIGH）**：身份证号（18 位，末位可 X）、护照号（E/G/D/S/P/H + 8 位）、
 *    银行卡号（15–19 位纯数字）。命中即整条摘要降级为安全元信息（相册/文件名/时间），
 *    原视觉摘要与 OCR 文本一律不入库。
 * 2. **文本类（MEDIUM）**：手机号、邮箱、订单号、验证码。逐项替换为 `[xx已脱敏]` 占位，
 *    其余描述保留，可入库；OCR 文本只用于敏感度判定，永不落库。
 * 3. **人脸（MEDIUM）**：不落任何身份字段——模型返回的 `personNames` 全部丢弃；
 *    若摘要正文泄露了这些人名，替换为 `[人物已脱敏]`。场景/人数等非身份描述保留。
 *
 * 保守优先：无法确认是否为证件的长数字串按证件处理（宁可多脱敏，不漏个人信息）。
 */
class ImageMemoryPrivacyFilter {

    fun sanitizeText(raw: String): SanitizedText {
        if (raw.isBlank()) return SanitizedText(raw, emptyList(), ImageSensitivity.LOW)
        var text = raw
        val hits = linkedSetOf<RedactionKind>()

        // 证件类：先身份证（18 位，含 X），再护照，最后银行卡（15–19 位纯数字）。
        text = replaceAll(text, ID_CARD_REGEX, "[证件号已脱敏]", RedactionKind.ID_CARD, hits)
        text = replaceAll(text, PASSPORT_REGEX, "[证件号已脱敏]", RedactionKind.PASSPORT, hits)
        text = replaceAll(text, BANK_CARD_REGEX, "[银行卡号已脱敏]", RedactionKind.BANK_CARD, hits)

        // 文本类。
        text = replaceAll(text, PHONE_REGEX, "[手机号已脱敏]", RedactionKind.PHONE, hits)
        text = replaceAll(text, EMAIL_REGEX, "[邮箱已脱敏]", RedactionKind.EMAIL, hits)
        text = replaceAll(text, ORDER_NO_REGEX, "[订单号已脱敏]", RedactionKind.ORDER_NO, hits)
        text = replaceAll(
            text,
            VERIFICATION_CODE_REGEX,
            "[验证码已脱敏]",
            RedactionKind.VERIFICATION_CODE,
            hits
        )

        val sensitivity = when {
            hits.any { it == RedactionKind.ID_CARD || it == RedactionKind.PASSPORT || it == RedactionKind.BANK_CARD } -> ImageSensitivity.HIGH
            hits.isNotEmpty() -> ImageSensitivity.MEDIUM
            else -> ImageSensitivity.LOW
        }
        return SanitizedText(text, hits.toList(), sensitivity)
    }

    /**
     * 合成最终摘要：证件类命中 → 安全元信息兜底；否则使用已脱敏的视觉摘要。
     * [caption] 为 null 或摘要为空时走元信息兜底（VLM 不可用不丢条目）。
     */
    fun buildSafeSummary(
        item: GalleryImageItem,
        fallbackSummary: String,
        caption: VisionCaption?
    ): SanitizedSummary {
        val fallback = sanitizeText(fallbackSummary)
        if (caption == null || caption.summary.isBlank()) {
            return SanitizedSummary(
                summary = if (fallback.sensitivity == ImageSensitivity.HIGH) {
                    genericHighSensitivitySummary(item)
                } else {
                    fallback.text
                },
                sensitivity = fallback.sensitivity,
                redactions = fallback.redactions,
                facePolicyApplied = false
            )
        }

        var summaryText = caption.summary
        val redactions = linkedSetOf<RedactionKind>()
        var faceApplied = false

        if (caption.containsFace) {
            faceApplied = true
            // 人脸策略：模型给出的人名一律不落库，正文中泄露的也一并替换。
            for (name in caption.personNames) {
                if (name.isNotBlank() && summaryText.contains(name)) {
                    summaryText = summaryText.replace(name, "[人物已脱敏]")
                    redactions += RedactionKind.PERSON_NAME
                }
            }
        }

        val sanitizedSummary = sanitizeText(summaryText)
        // OCR 文本只参与判定，不落库；命中证件类即 HIGH。
        val sanitizedOcr = sanitizeText(caption.extractedText)
        redactions += sanitizedSummary.redactions
        redactions += sanitizedOcr.redactions

        val highSensitivity = sanitizedSummary.sensitivity == ImageSensitivity.HIGH ||
            sanitizedOcr.sensitivity == ImageSensitivity.HIGH
        if (highSensitivity) {
            return SanitizedSummary(
                summary = genericHighSensitivitySummary(item),
                sensitivity = ImageSensitivity.HIGH,
                redactions = redactions.toList(),
                facePolicyApplied = faceApplied
            )
        }

        val sensitivity = when {
            faceApplied || redactions.isNotEmpty() -> ImageSensitivity.MEDIUM
            else -> ImageSensitivity.LOW
        }
        return SanitizedSummary(
            summary = sanitizedSummary.text,
            sensitivity = sensitivity,
            redactions = redactions.toList(),
            facePolicyApplied = faceApplied
        )
    }

    private fun genericHighSensitivitySummary(item: GalleryImageItem): String {
        val bucket = sanitizeText(item.bucketName.orEmpty()).text
        val fileName = sanitizeText(item.fileName).text
        return "图片包含证件类高敏感信息，已省略细节（相册：${bucket.ifBlank { "未知" }}，文件：$fileName）"
    }

    private fun replaceAll(
        text: String,
        regex: Regex,
        replacement: String,
        kind: RedactionKind,
        hits: MutableSet<RedactionKind>
    ): String {
        if (!regex.containsMatchIn(text)) return text
        hits += kind
        return regex.replace(text, replacement)
    }

    private companion object {
        /** 18 位身份证（末位可 X）。 */
        val ID_CARD_REGEX = Regex("""(?<!\d)\d{17}[\dXx](?!\d)""")

        /** 护照号：E/G/D/S/P/H + 8 位数字。 */
        val PASSPORT_REGEX = Regex("""(?<![A-Za-z0-9])[EGDSPH]\d{8}(?![A-Za-z0-9])""")

        /** 银行卡号：15–19 位纯数字（在身份证之后执行，避免重复命中）。 */
        val BANK_CARD_REGEX = Regex("""(?<!\d)\d{15,19}(?!\d)""")

        val PHONE_REGEX = Regex("""(?<!\d)1[3-9]\d{9}(?!\d)""")
        val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

        /** 订单号：仅匹配「订单号：xxx」这类带标签的字段，避免误伤普通编号。 */
        val ORDER_NO_REGEX = Regex("""(?:订单号|订单编号|运单号)\s*[:：]?\s*[A-Za-z0-9-]{6,}""")

        /** 验证码：仅匹配「验证码：123456」这类带标签字段。 */
        val VERIFICATION_CODE_REGEX = Regex("""(?:验证码|校验码|动态码)\s*[:：]?\s*\d{4,8}""")
    }
}
