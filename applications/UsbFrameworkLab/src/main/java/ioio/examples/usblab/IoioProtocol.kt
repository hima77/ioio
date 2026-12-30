package ioio.examples.usblab

/*
 * IOIO 와이어 프로토콜의 아주 작은 부분집합.
 * 전체 명세: docs/ioio/02_protocol.md, 원본: IOIOLibCore/.../impl/IOIOProtocol.java,
 * 펌웨어: firmware/app_layer_v1/protocol.c (MessageDone 의 switch).
 *
 * 규칙: [opcode 1B][고정 길이 인자], 비트필드는 LSB 부터, 다바이트 값은 little endian.
 * 같은 opcode 가 방향에 따라 다른 의미일 수 있다 (예: 0x04 = Host→IOIO SET_DIGITAL_OUT_LEVEL,
 * IOIO→Host REPORT_DIGITAL_IN_STATUS).
 */

/** Host → IOIO 명령 인코더. */
object IoioCmd {
    const val NUM_PINS_OTG = 47

    fun softReset() = bytes(0x01)

    /** 인터페이스 협상. 8자 ASCII, 예: "IOIO0003". 응답은 CHECK_INTERFACE_RESPONSE. */
    fun checkInterface(id: String): ByteArray {
        val ascii = id.toByteArray(Charsets.US_ASCII)
        require(ascii.size == 8) { "interface id must be 8 chars" }
        return byteArrayOf(0x02) + ascii
    }

    /** [0x03][pin<<2 | value<<1 | openDrain] */
    fun setPinDigitalOut(pin: Int, value: Boolean, openDrain: Boolean) =
        bytes(0x03, (checkPin(pin) shl 2) or (if (value) 0x02 else 0) or (if (openDrain) 0x01 else 0))

    /** [0x04][pin<<2 | level] */
    fun setDigitalOutLevel(pin: Int, level: Boolean) =
        bytes(0x04, (checkPin(pin) shl 2) or (if (level) 1 else 0))

    /** [0x05][pin<<2 | pull]  pull: 0=floating, 1=pull-up, 2=pull-down */
    fun setPinDigitalIn(pin: Int, pull: Int) = bytes(0x05, (checkPin(pin) shl 2) or (pull and 0x03))

    /** [0x06][pin<<2 | enable] — 켜면 IOIO 가 에코 후 현재 레벨을 즉시 한 번 보고하고, 이후 변화 시마다 보고. */
    fun setChangeNotify(pin: Int, enable: Boolean) =
        bytes(0x06, (checkPin(pin) shl 2) or (if (enable) 1 else 0))

    /** IOIO 가 0x1D 를 에코한 뒤 채널을 닫는다. */
    fun softClose() = bytes(0x1D)

    // 펌웨어는 pin >= NUM_PINS 이면 CHECK 실패 → 연결 자체를 끊는다. 앱에서 먼저 막는다.
    private fun checkPin(pin: Int): Int {
        require(pin in 0 until NUM_PINS_OTG) { "pin $pin out of range" }
        return pin
    }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
}

/** IOIO → Host 메시지 (이 예제가 받을 수 있는 것만). */
sealed class IoioMessage {
    data class Establish(val hardware: String, val bootloader: String, val firmware: String) : IoioMessage()
    data class CheckInterfaceResponse(val supported: Boolean) : IoioMessage()
    data class DigitalIn(val pin: Int, val level: Boolean) : IoioMessage()
    data class ChangeNotifyEcho(val pin: Int, val enabled: Boolean) : IoioMessage()
    object SoftReset : IoioMessage() { override fun toString() = "SoftReset(echo)" }
    object SoftClose : IoioMessage() { override fun toString() = "SoftClose(echo)" }
    data class Unknown(val opcode: Int, val rest: String) : IoioMessage()
}

/**
 * 바이트 스트림 → 메시지. USB 전송 단위와 메시지 경계는 무관하므로
 * (한 번의 read 에 여러 메시지, 또는 메시지 일부만 올 수 있다) 누적 버퍼로 처리한다.
 */
class IoioParser(private val onMessage: (IoioMessage) -> Unit) {
    private val buf = java.io.ByteArrayOutputStream()

    fun feed(data: ByteArray, off: Int, len: Int) {
        buf.write(data, off, len)
        var pending = buf.toByteArray()
        var pos = 0
        while (pos < pending.size) {
            val op = pending[pos].toInt() and 0xFF
            val need = lengthOf(op)
            if (need < 0) {
                // 모르는 opcode: 길이를 알 수 없으므로 동기를 잃는다. 나머지를 그대로 보여주고 버린다.
                onMessage(IoioMessage.Unknown(op, Hex.of(pending, pos + 1, pending.size - pos - 1)))
                pos = pending.size
                break
            }
            if (pending.size - pos < need) break // 아직 덜 왔다
            onMessage(decode(op, pending, pos))
            pos += need
        }
        buf.reset()
        if (pos < pending.size) buf.write(pending, pos, pending.size - pos)
        pending = ByteArray(0)
    }

    private fun lengthOf(op: Int) = when (op) {
        0x00 -> 1 + 4 + 8 + 8 + 8 // ESTABLISH_CONNECTION: magic "IOIO" + hw + bootloader + firmware
        0x01 -> 1                 // SOFT_RESET 에코
        0x02 -> 2                 // CHECK_INTERFACE_RESPONSE
        0x04 -> 2                 // REPORT_DIGITAL_IN_STATUS
        0x06 -> 2                 // SET_CHANGE_NOTIFY 에코
        0x1D -> 1                 // SOFT_CLOSE 에코
        0x23 -> 1                 // SYNC 에코
        else -> -1
    }

    private fun decode(op: Int, b: ByteArray, p: Int): IoioMessage = when (op) {
        0x00 -> {
            val magic = String(b, p + 1, 4, Charsets.US_ASCII)
            if (magic != "IOIO") IoioMessage.Unknown(op, "bad magic '$magic'")
            else IoioMessage.Establish(
                String(b, p + 5, 8, Charsets.US_ASCII),
                String(b, p + 13, 8, Charsets.US_ASCII),
                String(b, p + 21, 8, Charsets.US_ASCII),
            )
        }
        0x01 -> IoioMessage.SoftReset
        0x02 -> IoioMessage.CheckInterfaceResponse((b[p + 1].toInt() and 0x01) == 1)
        0x04 -> (b[p + 1].toInt() and 0xFF).let { IoioMessage.DigitalIn(it shr 2, (it and 1) == 1) }
        0x06 -> (b[p + 1].toInt() and 0xFF).let { IoioMessage.ChangeNotifyEcho(it shr 2, (it and 1) == 1) }
        0x1D -> IoioMessage.SoftClose
        else -> IoioMessage.Unknown(op, "")
    }
}

object Hex {
    fun of(b: ByteArray, off: Int = 0, len: Int = b.size, max: Int = 64): String {
        val sb = StringBuilder()
        val n = minOf(len, max)
        for (i in 0 until n) {
            if (i > 0) sb.append(' ')
            sb.append(String.format("%02X", b[off + i].toInt() and 0xFF))
        }
        if (len > max) sb.append(" …(+").append(len - max).append(")")
        return sb.toString()
    }
}
