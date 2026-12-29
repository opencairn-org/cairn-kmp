package org.opencairn.cairn.core.data.recording

/** A FIT base type: its size, its id in a definition message and the value that means "not set". */
internal enum class FitType(
    val size: Int,
    val id: Int,
    val invalid: Long,
) {
    ENUM(1, 0x00, 0xFF),
    U8(1, 0x02, 0xFF),
    U16(2, 0x84, 0xFFFF),
    S32(4, 0x85, 0x7FFFFFFF),
    U32(4, 0x86, 0xFFFFFFFF),
    U32Z(4, 0x8C, 0),
}

/** One message layout: the local type it is written under, the global number and its fields. */
internal class FitMessage(
    val local: Int,
    val global: Int,
    vararg val fields: Pair<Int, FitType>,
)

/** The byte stream of a FIT file: 14-byte header, little-endian messages, CRC. */
internal class FitOutput {
    private var bytes = ByteArray(INITIAL_SIZE)
    private var size = HEADER_SIZE

    fun define(message: FitMessage) {
        u8(DEFINITION or message.local)
        u8(0) // reserved
        u8(0) // little-endian
        u16(message.global)
        u8(message.fields.size)
        for ((number, type) in message.fields) {
            u8(number)
            u8(type.size)
            u8(type.id)
        }
    }

    /** One data message; [values] in the order of the layout's fields, null for "not set". */
    fun data(
        message: FitMessage,
        vararg values: Long?,
    ) {
        require(values.size == message.fields.size) { "message ${message.global} takes ${message.fields.size} values" }
        u8(message.local)
        message.fields.forEachIndexed { i, (_, type) ->
            val value = values[i] ?: type.invalid
            repeat(type.size) { byte -> u8((value ushr (8 * byte)).toInt() and 0xFF) }
        }
    }

    /** Fills in the header and appends the file CRC. */
    fun finish(): ByteArray {
        val dataSize = size - HEADER_SIZE
        val header =
            byteArrayOf(
                HEADER_SIZE.toByte(),
                PROTOCOL_VERSION,
                (PROFILE_VERSION and 0xFF).toByte(),
                (PROFILE_VERSION ushr 8).toByte(),
                dataSize.toByte(),
                (dataSize ushr 8).toByte(),
                (dataSize ushr 16).toByte(),
                (dataSize ushr 24).toByte(),
                '.'.code.toByte(),
                'F'.code.toByte(),
                'I'.code.toByte(),
                'T'.code.toByte(),
            )
        header.copyInto(bytes)
        val headerCrc = crc16(bytes, 0, header.size)
        bytes[header.size] = headerCrc.toByte()
        bytes[header.size + 1] = (headerCrc ushr 8).toByte()
        u16(crc16(bytes, 0, size))
        return bytes.copyOf(size)
    }

    private fun u8(value: Int) {
        if (size == bytes.size) bytes = bytes.copyOf(bytes.size * 2)
        bytes[size++] = value.toByte()
    }

    private fun u16(value: Int) {
        u8(value and 0xFF)
        u8((value ushr 8) and 0xFF)
    }

    private companion object {
        const val HEADER_SIZE = 14
        const val INITIAL_SIZE = 16 * 1024
        const val DEFINITION = 0x40
        const val PROTOCOL_VERSION: Byte = 0x20
        const val PROFILE_VERSION = 2140
    }
}

private val CRC_TABLE =
    intArrayOf(
        0x0000,
        0xCC01,
        0xD801,
        0x1400,
        0xF001,
        0x3C00,
        0x2800,
        0xE401,
        0xA001,
        0x6C00,
        0x7800,
        0xB401,
        0x5000,
        0x9C01,
        0x8801,
        0x4400,
    )

/** The FIT CRC-16 over [length] bytes from [offset]. */
internal fun crc16(
    bytes: ByteArray,
    offset: Int,
    length: Int,
): Int {
    var crc = 0
    for (i in offset until offset + length) {
        val byte = bytes[i].toInt() and 0xFF
        var tmp = CRC_TABLE[crc and 0xF]
        crc = (crc ushr 4) and 0x0FFF
        crc = crc xor tmp xor CRC_TABLE[byte and 0xF]
        tmp = CRC_TABLE[crc and 0xF]
        crc = (crc ushr 4) and 0x0FFF
        crc = crc xor tmp xor CRC_TABLE[(byte ushr 4) and 0xF]
    }
    return crc
}
