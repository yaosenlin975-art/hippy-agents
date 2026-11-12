package com.lin.hippyagent.core.cron

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

object IntSetSerializer : KSerializer<Set<Int>> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("IntSet", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Set<Int>) {
        encoder.encodeString(value.sorted().joinToString(","))
    }

    override fun deserialize(decoder: Decoder): Set<Int> =
        decoder.decodeString().toIntSet()
}

object NullableIntSetSerializer : KSerializer<Set<Int>?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("NullableIntSet", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Set<Int>?) {
        encoder.encodeString(value?.sorted()?.joinToString(",") ?: "")
    }

    override fun deserialize(decoder: Decoder): Set<Int>? {
        val raw = decoder.decodeString()
        if (raw.isBlank()) return null
        return raw.toIntSet()
    }
}

private fun String.toIntSet(): Set<Int> =
    split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
