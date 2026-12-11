package com.parctube.app.player.sabr

import java.io.ByteArrayOutputStream

/**
 * Just enough protobuf for SABR: a writer for the request and a reader for the parts of the
 * answer. No generated code, so no protobuf runtime in the APK.
 */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun bytes(): ByteArray = out.toByteArray()

    private fun rawVarint(value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    private fun tag(field: Int, wireType: Int) = rawVarint(((field shl 3) or wireType).toLong())

    fun int(field: Int, value: Long?): ProtoWriter {
        if (value != null) { tag(field, 0); rawVarint(value) }
        return this
    }

    fun int(field: Int, value: Int?): ProtoWriter = int(field, value?.toLong())

    fun bool(field: Int, value: Boolean?): ProtoWriter = int(field, value?.let { if (it) 1L else 0L })

    /** sint32 (zigzag). */
    fun sint(field: Int, value: Int?): ProtoWriter = int(field, value?.let { ((it shl 1) xor (it shr 31)).toLong() and 0xFFFFFFFFL })

    fun float(field: Int, value: Float?): ProtoWriter {
        if (value != null) {
            tag(field, 5)
            val bits = java.lang.Float.floatToIntBits(value)
            for (i in 0 until 4) out.write((bits ushr (8 * i)) and 0xFF)
        }
        return this
    }

    fun bytes(field: Int, value: ByteArray?): ProtoWriter {
        if (value != null) { tag(field, 2); rawVarint(value.size.toLong()); out.write(value) }
        return this
    }

    fun string(field: Int, value: String?): ProtoWriter = bytes(field, value?.toByteArray())

    fun message(field: Int, build: ProtoWriter.() -> Unit): ProtoWriter = bytes(field, ProtoWriter().apply(build).bytes())
}

/** A decoded message: field number to the values seen for it, in order. */
class ProtoMessage(private val fields: Map<Int, List<Any>>) {
    fun long(field: Int): Long? = fields[field]?.lastOrNull() as? Long
    fun int(field: Int): Int? = long(field)?.toInt()
    fun bool(field: Int): Boolean? = long(field)?.let { it != 0L }
    fun bytes(field: Int): ByteArray? = fields[field]?.lastOrNull() as? ByteArray
    fun string(field: Int): String? = bytes(field)?.let { String(it) }
    fun message(field: Int): ProtoMessage? = bytes(field)?.let { ProtoReader.parse(it) }
    fun messages(field: Int): List<ProtoMessage> = fields[field].orEmpty().mapNotNull { (it as? ByteArray)?.let(ProtoReader::parse) }
    fun longs(field: Int): List<Long> = fields[field].orEmpty().flatMap { v ->
        when (v) {
            is Long -> listOf(v)
            is ByteArray -> ProtoReader.packedVarints(v) // packed repeated
            else -> emptyList()
        }
    }
    fun has(field: Int) = fields.containsKey(field)
}

object ProtoReader {
    fun parse(data: ByteArray): ProtoMessage {
        val fields = HashMap<Int, MutableList<Any>>()
        var pos = 0
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                require(pos < data.size) { "truncated varint" }
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b < 0x80) return result
                shift += 7
                require(shift < 64) { "varint too long" }
            }
        }
        while (pos < data.size) {
            val key = varint()
            val field = (key ushr 3).toInt()
            val value: Any = when ((key and 7).toInt()) {
                0 -> varint()
                1 -> { pos += 8; require(pos <= data.size); 0L }
                2 -> {
                    val len = varint().toInt()
                    require(len >= 0 && pos + len <= data.size) { "bad length" }
                    data.copyOfRange(pos, pos + len).also { pos += len }
                }
                5 -> {
                    require(pos + 4 <= data.size)
                    var bits = 0
                    for (i in 0 until 4) bits = bits or ((data[pos + i].toInt() and 0xFF) shl (8 * i))
                    pos += 4
                    bits.toLong()
                }
                else -> throw IllegalArgumentException("unsupported wire type in field $field")
            }
            fields.getOrPut(field) { ArrayList() }.add(value)
        }
        return ProtoMessage(fields)
    }

    fun packedVarints(data: ByteArray): List<Long> {
        val out = ArrayList<Long>()
        var pos = 0
        while (pos < data.size) {
            var result = 0L
            var shift = 0
            while (true) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b < 0x80) break
                shift += 7
            }
            out.add(result)
        }
        return out
    }
}
