package io.github.wahdanz.loystudio.protocol

/**
 * Kotlin port of the protocol core the Android background service needs (protocol/ in Python,
 * mobile/protocol/ in JS): framing, TLV, checksum, the notification parser, and the commands used by
 * the widget and alerts. Golden-tested against the same Python fixtures as the JS port
 * (app/src/test/.../ProtocolGoldenTest.kt).
 *
 * HARDWARE RULES (CLAUDE.md): cmd_type 4 (OTA) is never built; uploads are stop-and-wait (see
 * StopAndWaitTransport); live uploads go to the hidden slot and switch with dispatch + pgm_play.
 */

const val BLE_SERVICE_UUID = "0000fff0-0000-1000-8000-00805f9b34fb"
const val BLE_NOTIFY_CHAR_UUID = "0000fff1-0000-1000-8000-00805f9b34fb"
const val BLE_WRITE_CHAR_UUID = "0000fff2-0000-1000-8000-00805f9b34fb"

const val PACKET_TARGET_BROADCAST = 0xFFFF
const val FLAG_CHECKSUM = 0x80
const val FLAG_ACK_REQUIRED = 0x40
const val FLAG_DEFAULT = 0xC1

const val CMD_TYPE_SET = 2
const val CMD_TYPE_GET = 3
const val RESP_TYPE_SET_ACK = 130
const val RESP_TYPE_GET_ACK = 131
const val RESP_TYPE_UPGRADE_ACK = 132
const val RESP_TYPE_UPLOAD = 6

const val DEFAULT_BLE_CHUNK_SIZE = 180
const val DEFAULT_DATA_CHUNK_SIZE = 960

/** cmd_type 4 = firmware UPGRADE/OTA. Never sent: it can permanently brick the panel. */
val FORBIDDEN_CMD_TYPES = setOf(4)

object Tlv {
    const val POWER = 4
    const val TIMING = 5
    const val LIGHT = 6
    const val DELETE = 8
    const val DATA_SAVE = 9
    const val DEV_INFO = 10
    const val ID_PRO = 12
    const val ID_RECT = 13
    const val ID_ITEM = 14
    const val ITEM_CTRL = 17
    const val DATA_META = 18
    const val DATA_CHUNK = 19
    const val ANIMATE = 20
    const val DISPATCH = 24
    const val COVER_PRO = 25
    const val PARAM_DEV = 27
    const val PRO_PROP = 28
    const val RECT_POS = 29
    const val ROTATE = 47
    const val GAME = 48
    const val PGM_PLAY = 54
    const val MIRROR = 58
}

// ---------------------------------------------------------------------------------------------
// Bytes
// ---------------------------------------------------------------------------------------------

/** Python `bytes([...])`: every value must already be in 0..255. */
fun bytesOf(vararg values: Int): ByteArray {
    val out = ByteArray(values.size)
    for ((i, v) in values.withIndex()) {
        require(v in 0..0xFF) { "bytes must be in range(0, 256), got $v" }
        out[i] = v.toByte()
    }
    return out
}

fun concat(vararg parts: ByteArray): ByteArray {
    val out = ByteArray(parts.sumOf { it.size })
    var off = 0
    for (p in parts) {
        p.copyInto(out, off)
        off += p.size
    }
    return out
}

fun concat(parts: List<ByteArray>): ByteArray = concat(*parts.toTypedArray())

/** Little-endian `struct.pack("<" + fmt, ...)` for the 'B' (uint8) and 'H' (uint16) codes. */
fun pack(fmt: String, vararg values: Int): ByteArray {
    require(fmt.length == values.size) { "pack('$fmt') expects ${fmt.length} values, got ${values.size}" }
    val out = ArrayList<Byte>()
    for ((i, code) in fmt.withIndex()) {
        val v = values[i]
        when (code) {
            'B' -> {
                require(v in 0..0xFF) { "pack('$fmt'): value $v out of range for 'B'" }
                out.add(v.toByte())
            }
            'H' -> {
                require(v in 0..0xFFFF) { "pack('$fmt'): value $v out of range for 'H'" }
                out.add((v and 0xFF).toByte())
                out.add(((v shr 8) and 0xFF).toByte())
            }
            else -> throw IllegalArgumentException("pack: unsupported format code '$code'")
        }
    }
    return out.toByteArray()
}

fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
fun ByteArray.u16le(i: Int): Int = u8(i) or (u8(i + 1) shl 8)
fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "hex string has odd length" }
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

// ---------------------------------------------------------------------------------------------
// Framing
// ---------------------------------------------------------------------------------------------

/** TLV length in the protocol's 1/2/3-byte scheme (module a829 D()). */
fun encodeTlvLength(length: Int): ByteArray = when {
    length < 0 -> throw IllegalArgumentException("TLV length must be non-negative, got $length")
    length < 128 -> bytesOf(length)
    length < 256 -> bytesOf(0x81, length)
    length <= 0xFFFF -> bytesOf(0x82, length and 0xFF, (length shr 8) and 0xFF)
    else -> throw IllegalArgumentException("TLV length exceeds 65535: $length")
}

/** Returns (length, bytesConsumed). */
fun decodeTlvLength(data: ByteArray, offset: Int): Pair<Int, Int> {
    require(offset < data.size) { "Truncated TLV length" }
    return when (data.u8(offset)) {
        0x81 -> {
            require(offset + 1 < data.size) { "Truncated 2-byte TLV length" }
            data.u8(offset + 1) to 2
        }
        0x82 -> {
            require(offset + 2 < data.size) { "Truncated 3-byte TLV length" }
            data.u16le(offset + 1) to 3
        }
        else -> data.u8(offset) to 1
    }
}

fun encodeTlv(tag: Int, value: ByteArray = ByteArray(0)): ByteArray =
    concat(bytesOf(tag and 0xFF), encodeTlvLength(value.size), value)

/** 16-bit additive checksum modulo 65536. */
fun computeChecksum(bytes: ByteArray, end: Int = bytes.size): Int {
    var sum = 0
    for (i in 0 until end) sum += bytes[i].toInt() and 0xFF
    return sum and 0xFFFF
}

fun verifyChecksum(frame: ByteArray): Boolean =
    frame.size >= 12 && frame.u16le(frame.size - 2) == computeChecksum(frame, frame.size - 2)

/**
 * [0..1] AA 55 | [2..3] target | [4..5] body_len | [6..7] sno | [8] flags | [9] cmd_type
 * [10..] TLV payload | [-2..] checksum (uint16 LE, if flags & 0x80)
 */
fun buildFrame(
    tlvPayload: ByteArray,
    sno: Int,
    cmdType: Int,
    flags: Int = FLAG_DEFAULT,
    target: Int = PACKET_TARGET_BROADCAST,
): ByteArray {
    check((cmdType and 0xFF) !in FORBIDDEN_CMD_TYPES) {
        "Refusing to build an OTA/firmware-upgrade frame (cmd_type 4): risk of bricking the panel"
    }
    val hasChecksum = (flags and FLAG_CHECKSUM) != 0
    val bodyLen = tlvPayload.size + (if (hasChecksum) 2 else 0) + 4
    val frame = concat(
        pack("HHHHBB", 0x55AA, target and 0xFFFF, bodyLen and 0xFFFF, sno and 0xFFFF, flags and 0xFF, cmdType and 0xFF),
        tlvPayload,
    )
    return if (hasChecksum) concat(frame, pack("H", computeChecksum(frame))) else frame
}

fun splitBleWrites(frame: ByteArray, chunkSize: Int = DEFAULT_BLE_CHUNK_SIZE): List<ByteArray> {
    require(chunkSize > 0) { "chunkSize must be > 0" }
    return (frame.indices step chunkSize).map { frame.copyOfRange(it, minOf(frame.size, it + chunkSize)) }
}

class Packet(val sno: Int, val flags: Int, val cmdType: Int, val payload: ByteArray, val raw: ByteArray)

/** Streaming reassembly of FFF1 notifications into frames (same rules as framing.py / framing.js). */
class PacketParser {
    private var buf = ByteArray(0)

    fun reset() {
        buf = ByteArray(0)
    }

    fun feed(chunk: ByteArray): List<Packet> {
        val packets = ArrayList<Packet>()
        if (chunk.isEmpty()) return packets
        buf = concat(buf, chunk)
        while (buf.size >= 10) {
            val idx = findMagic(buf)
            if (idx < 0) {
                // Keep a trailing 0xAA in case the magic is split across notifications
                buf = if (buf.u8(buf.size - 1) == 0xAA) bytesOf(0xAA) else ByteArray(0)
                break
            }
            if (idx > 0) buf = buf.copyOfRange(idx, buf.size)
            if (buf.size < 10) break
            val totalLen = buf.u16le(4) + 6
            if (totalLen < 10 || totalLen > 4096) {
                buf = buf.copyOfRange(2, buf.size)
                continue
            }
            if (buf.size < totalLen) break
            val raw = buf.copyOfRange(0, totalLen)
            val flags = raw.u8(8)
            val hasChecksum = (flags and FLAG_CHECKSUM) != 0
            if (hasChecksum && !verifyChecksum(raw)) {
                buf = buf.copyOfRange(2, buf.size)
                continue
            }
            buf = buf.copyOfRange(totalLen, buf.size)
            val payload = if (hasChecksum) raw.copyOfRange(10, raw.size - 2) else raw.copyOfRange(10, raw.size)
            packets.add(Packet(raw.u16le(6), flags, raw.u8(9), payload, raw))
        }
        if (buf.size > 4096) buf = ByteArray(0)
        return packets
    }

    private fun findMagic(b: ByteArray): Int {
        for (i in 0 until b.size - 1) if (b.u8(i) == 0xAA && b.u8(i + 1) == 0x55) return i
        return -1
    }
}

// ---------------------------------------------------------------------------------------------
// Commands (subset used by the service; names follow protocol/commands.py)
// ---------------------------------------------------------------------------------------------

object Commands {
    fun getDevInfoAll(sno: Int = 1): ByteArray = buildFrame(
        concat(encodeTlv(Tlv.DEV_INFO), encodeTlv(Tlv.PARAM_DEV), encodeTlv(Tlv.POWER), encodeTlv(Tlv.LIGHT)),
        sno, CMD_TYPE_GET,
    )

    fun setPower(on: Boolean, sno: Int = 1): ByteArray =
        buildFrame(encodeTlv(Tlv.POWER, bytesOf(0, if (on) 1 else 0)), sno, CMD_TYPE_SET)

    /** Fixed brightness, clamped to 1..15. */
    fun setBrightness(level: Int, sno: Int = 1): ByteArray =
        buildFrame(encodeTlv(Tlv.LIGHT, bytesOf(0, level.coerceIn(1, 15))), sno, CMD_TYPE_SET)

    /** RTC sync. `ms` is milliseconds (Python passes microsecond // 1000). */
    fun syncTime(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, ms: Int, sno: Int = 1): ByteArray =
        buildFrame(
            encodeTlv(Tlv.TIMING, pack("HBBBBBH", maxOf(0, year - 2000), month, day, hour, minute, second, ms)),
            sno, CMD_TYPE_SET,
        )

    fun syncTimeNow(sno: Int = 1): ByteArray {
        val c = java.util.Calendar.getInstance()
        return syncTime(
            c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH),
            c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), c.get(java.util.Calendar.SECOND),
            c.get(java.util.Calendar.MILLISECOND), sno,
        )
    }

    /** Delete specific 1-based program ids. */
    fun deletePrograms(programIds1Based: List<Int>, sno: Int = 1): ByteArray =
        buildFrame(
            encodeTlv(Tlv.DELETE, bytesOf(0, *programIds1Based.map { (it - 1) and 0xFF }.toIntArray())),
            sno, CMD_TYPE_SET,
        )

    /** Switch to a stored program (1-based id). Only temporary on its own: pair it with pgmPlay. */
    fun dispatchProgram(
        programId: Int,
        playFixedTime: Int? = null,
        playLoop: Int? = null,
        ignorePgmCmd: Int = 0,
        sno: Int = 1,
    ): ByteArray {
        val tail = when {
            playFixedTime != null -> concat(bytesOf(1), pack("H", playFixedTime))
            playLoop != null -> concat(bytesOf(0), pack("H", playLoop))
            else -> bytesOf(0xFF)
        }
        val body = concat(bytesOf(2, (programId - 1) and 0xFF, ignorePgmCmd and 0xFF), tail)
        return buildFrame(encodeTlv(Tlv.DISPATCH, body), sno, CMD_TYPE_SET)
    }

    /** HARDWARE NOTE: model=1 `index` is the LIST POSITION, not the slot id (CLAUDE.md #6). */
    fun pgmPlay(model: Int = 0, index: Int = 0, idsPro: List<Int>? = null, sno: Int = 1): ByteArray {
        val body = arrayListOf(model and 0xFF, index and 0xFF)
        idsPro?.forEach { body.add((it - 1) and 0xFF) }
        return buildFrame(encodeTlv(Tlv.PGM_PLAY, bytesOf(*body.toIntArray())), sno, CMD_TYPE_SET)
    }

    /** Built-in game key (TLV 0x30). EXIT (101) leaves a game / built-in modal mode. */
    const val GAME_EXIT = 101
    const val GAME_LEFT = 37
    const val GAME_START = 115

    fun gameAction(code: Int, sno: Int = 1, unack: Boolean = false): ByteArray =
        buildFrame(encodeTlv(Tlv.GAME, bytesOf(code)), sno, CMD_TYPE_SET, if (unack) 0x81 else FLAG_DEFAULT)

    // --- graphic programs (module a829 ce/re/R/de) -------------------------------------------

    private fun programHeaderTlv(idPro0: Int, width: Int, height: Int, dataSave: Int, playLoop: Int, playFixedTime: Int?): ByteArray {
        val parts = ArrayList<ByteArray>()
        if (idPro0 != 0xFF) parts.add(encodeTlv(Tlv.COVER_PRO, bytesOf(0, idPro0)))
        parts.add(encodeTlv(Tlv.DATA_SAVE, bytesOf(1 - dataSave)))
        parts.add(encodeTlv(Tlv.ID_PRO, bytesOf(idPro0)))
        val fixed = playFixedTime != null && playFixedTime > 0
        parts.add(encodeTlv(Tlv.PRO_PROP, pack("BBHH", 0, if (fixed) 1 else 0, if (fixed) playFixedTime!! else playLoop, 3)))
        parts.add(encodeTlv(Tlv.ID_RECT, bytesOf(0)))
        parts.add(encodeTlv(Tlv.RECT_POS, pack("HHHHB", 0, 0, width, height, 0)))
        return concat(parts)
    }

    private fun dataChunkTlvs(raw: ByteArray, idPro0: Int, dataSave: Int, chunkSize: Int): List<ByteArray> {
        val total = maxOf(1, (raw.size + chunkSize - 1) / chunkSize)
        val prefix = concat(
            encodeTlv(Tlv.DATA_SAVE, bytesOf(1 - dataSave)),
            encodeTlv(Tlv.ID_PRO, bytesOf(idPro0)),
            encodeTlv(Tlv.ID_RECT, bytesOf(0)),
            encodeTlv(Tlv.ID_ITEM, bytesOf(0)),
        )
        return (0 until total).map { idx ->
            val chunk = raw.copyOfRange(minOf(raw.size, idx * chunkSize), minOf(raw.size, (idx + 1) * chunkSize))
            concat(prefix, encodeTlv(Tlv.DATA_META, pack("HHHB", total, idx, chunkSize, 0)), encodeTlv(Tlv.DATA_CHUNK, chunk))
        }
    }

    private fun wrapBundles(bundles: List<ByteArray>, startSno: Int, maxSinglePktTlv: Int = 997): List<ByteArray> {
        if (bundles.sumOf { it.size } <= maxSinglePktTlv) return listOf(buildFrame(concat(bundles), startSno, CMD_TYPE_SET))
        var sno = startSno
        return bundles.map { b -> buildFrame(b, sno, CMD_TYPE_SET).also { sno = (sno + 1) and 0xFFFF } }
    }

    /** Frames to upload a graphic resource (YSTP01 container or raw GIF bytes). */
    fun graphicProgramFrames(
        resource: ByteArray,
        width: Int,
        height: Int,
        programId: Int = 1,
        startSno: Int = 1,
        speed: Int = 9,
        timeStay: Int = 3,
        typeAni: Int = 1,
        playLoop: Int = 1,
        playFixedTime: Int? = null,
        showNow: Boolean = true,
        dataSave: Int = 0,
        chunkSize: Int = DEFAULT_DATA_CHUNK_SIZE,
    ): List<ByteArray> {
        val idPro0 = (programId - 1) and 0xFF
        val fixed = playFixedTime != null && playFixedTime > 0
        val bundles = arrayListOf(programHeaderTlv(idPro0, width, height, dataSave, playLoop, playFixedTime))
        val itemCtrl = concat(bytesOf(if (fixed) 1 else 0), pack("H", if (fixed) playFixedTime!! else playLoop), bytesOf(10))
        bundles.add(
            concat(
                encodeTlv(Tlv.DATA_SAVE, bytesOf(1 - dataSave)),
                encodeTlv(Tlv.ID_PRO, bytesOf(idPro0)),
                encodeTlv(Tlv.ID_RECT, bytesOf(0)),
                encodeTlv(Tlv.ID_ITEM, bytesOf(0)),
                encodeTlv(Tlv.ANIMATE, bytesOf(typeAni and 0xFF, speed and 0xFF, timeStay and 0xFF)),
                encodeTlv(Tlv.ITEM_CTRL, itemCtrl),
            ),
        )
        bundles.addAll(dataChunkTlvs(resource, idPro0, dataSave, chunkSize))
        if (showNow) {
            val disp = if (fixed) pack("BBBBH", 2, idPro0, 0, 1, playFixedTime!!) else pack("BBBB", 2, idPro0, 0, 0xFF)
            bundles.add(encodeTlv(Tlv.DISPATCH, disp))
        }
        return wrapBundles(bundles, startSno)
    }

    /** Raw GIF via the hardware's native GIF passthrough (timeStay defaults to 0, like Python). */
    fun gifProgramFrames(
        gif: ByteArray,
        width: Int,
        height: Int,
        programId: Int = 1,
        startSno: Int = 1,
        speed: Int = 9,
        timeStay: Int = 0,
        showNow: Boolean = true,
        dataSave: Int = 0,
        chunkSize: Int = DEFAULT_DATA_CHUNK_SIZE,
    ): List<ByteArray> {
        require(gif.size >= 3 && gif[0] == 'G'.code.toByte() && gif[1] == 'I'.code.toByte() && gif[2] == 'F'.code.toByte()) {
            "Payload does not start with GIF header"
        }
        return graphicProgramFrames(
            gif, width, height, programId = programId, startSno = startSno, speed = speed, timeStay = timeStay,
            showNow = showNow, dataSave = dataSave, chunkSize = chunkSize,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Decoder (ACK status + the GET fields the service reads)
// ---------------------------------------------------------------------------------------------

data class Response(
    val sno: Int,
    val cmdType: Int,
    /** "ok", "failed" or "unknown" (decoder.py). */
    val status: String,
    val errcode: Int? = null,
    val powerOn: Boolean? = null,
    val brightness: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val devId: String? = null,
    val model: String? = null,
)

fun decodeResponse(pkt: Packet): Response {
    when (pkt.cmdType) {
        RESP_TYPE_SET_ACK, RESP_TYPE_UPGRADE_ACK -> {
            val p = pkt.payload
            return when {
                p.isEmpty() -> Response(pkt.sno, pkt.cmdType, "failed", 255)
                p.u8(0) == 0 -> Response(pkt.sno, pkt.cmdType, "ok")
                else -> Response(pkt.sno, pkt.cmdType, "failed", p.u8(0))
            }
        }
        RESP_TYPE_GET_ACK, RESP_TYPE_UPLOAD -> {
            var r = Response(pkt.sno, pkt.cmdType, "ok")
            val p = pkt.payload
            var pos = 0
            while (pos < p.size) {
                val tag = p.u8(pos)
                pos += 1
                if (pos >= p.size) break
                val (len, used) = decodeTlvLength(p, pos)
                pos += used
                val v = p.copyOfRange(minOf(pos, p.size), minOf(p.size, pos + len))
                pos += len
                r = when {
                    tag == Tlv.POWER && v.size >= 2 && v.u8(0) == 0 -> r.copy(powerOn = v.u8(1) != 0)
                    tag == Tlv.LIGHT && v.size >= 2 && v.u8(0) == 0 -> r.copy(brightness = v.u8(1))
                    tag == Tlv.PARAM_DEV && v.size >= 5 -> r.copy(width = v.u16le(1), height = v.u16le(3))
                    tag == Tlv.DEV_INFO -> {
                        val parts = String(v.map { if (it >= 0) it.toInt().toChar() else '�' }.toCharArray()).split(',')
                        if (parts.size >= 4) r.copy(devId = parts[0], model = parts[3]) else r
                    }
                    else -> r
                }
            }
            return r
        }
        else -> return Response(pkt.sno, pkt.cmdType, "unknown")
    }
}
