package ioio.examples.usblab

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IoioProtocolTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun establish(): ByteArray =
        byteArrayOf(0x00) + "IOIO".toByteArray() + "SPRK0020".toByteArray() +
            "IOIO0402".toByteArray() + "IOIO0506".toByteArray()

    @Test
    fun encodesCommandsLikeIoioLib() {
        // IOIOProtocol.setPinDigitalOut(0, true, OPEN_DRAIN) -> 03, (0<<2)|2|1
        assertArrayEquals(bytes(0x03, 0x03), IoioCmd.setPinDigitalOut(0, true, true))
        assertArrayEquals(bytes(0x04, (5 shl 2) or 1), IoioCmd.setDigitalOutLevel(5, true))
        assertArrayEquals(bytes(0x05, (46 shl 2) or 1), IoioCmd.setPinDigitalIn(46, 1))
        assertArrayEquals(bytes(0x06, (1 shl 2) or 1), IoioCmd.setChangeNotify(1, true))
        assertArrayEquals(byteArrayOf(0x02) + "IOIO0003".toByteArray(), IoioCmd.checkInterface("IOIO0003"))
        assertArrayEquals(bytes(0x1D), IoioCmd.softClose())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPinOutOfRange() {
        IoioCmd.setPinDigitalOut(47, true, false)
    }

    @Test
    fun parsesMessagesSplitAcrossReads() {
        val got = ArrayList<IoioMessage>()
        val p = IoioParser { got += it }
        val stream = establish() + bytes(0x02, 0x01, 0x04, (7 shl 2) or 1, 0x1D)
        // 일부러 3바이트씩 잘라서 넣는다 (USB 전송 경계 != 메시지 경계)
        var i = 0
        while (i < stream.size) {
            val n = minOf(3, stream.size - i)
            p.feed(stream, i, n)
            i += n
        }
        assertEquals(
            listOf(
                IoioMessage.Establish("SPRK0020", "IOIO0402", "IOIO0506"),
                IoioMessage.CheckInterfaceResponse(true),
                IoioMessage.DigitalIn(7, true),
                IoioMessage.SoftClose,
            ),
            got,
        )
    }

    @Test
    fun parsesManyMessagesInOneRead() {
        val got = ArrayList<IoioMessage>()
        val p = IoioParser { got += it }
        val stream = bytes(0x06, (3 shl 2) or 1, 0x04, (3 shl 2), 0x01)
        p.feed(stream, 0, stream.size)
        assertEquals(
            listOf(IoioMessage.ChangeNotifyEcho(3, true), IoioMessage.DigitalIn(3, false), IoioMessage.SoftReset),
            got,
        )
    }

    @Test
    fun reportsUnknownOpcode() {
        val got = ArrayList<IoioMessage>()
        IoioParser { got += it }.feed(bytes(0x0B, 0x10, 0x20), 0, 3)
        assertEquals(1, got.size)
        assertTrue(got[0] is IoioMessage.Unknown)
    }
}
