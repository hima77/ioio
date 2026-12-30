package ioio.examples.usblab

import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * IOIO 와의 바이트 파이프. Host 모드와 Accessory 모드가 같은 인터페이스를 구현한다.
 * (IOIOLib 의 IOIOConnection 과 같은 역할)
 */
interface IoioLink {
    val name: String
    val readBufferSize: Int

    /** 연결 직후 이미 받아 둔 바이트 (Accessory 핸드셰이크에서 0x01 뒤에 붙어 온 것). */
    val initialBytes: ByteArray

    @Throws(IOException::class)
    fun write(data: ByteArray)

    /** >0: 받은 바이트 수, 0: 이번엔 데이터 없음(타임아웃), -1: 링크 끝. */
    @Throws(IOException::class)
    fun read(buf: ByteArray): Int

    fun close()
}

// ---------------------------------------------------------------------------------------------
// Host 모드: Android = USB host, IOIO-OTG = CDC-ACM 장치 (VID 1B4F / PID 0008)
//   UsbManager.openDevice()  → UsbService.openDevice() → UsbHostManager.openDevice()
//                             → JNI nativeOpenDevice() → /dev/bus/usb/BBB/DDD 의 fd
//   이후 claimInterface / controlTransfer / bulkTransfer 는 system_server 를 거치지 않고
//   앱 프로세스에서 그 fd 로 usbdevfs ioctl 을 직접 호출한다 (libusbhost).
// ---------------------------------------------------------------------------------------------
class HostLink private constructor(
    private val conn: UsbDeviceConnection,
    private val ctrlIf: UsbInterface,
    private val dataIf: UsbInterface,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint,
) : IoioLink {
    @Volatile private var closed = false
    private var fastFailures = 0

    override val name = "Host(CDC)"
    override val readBufferSize = 1024
    override val initialBytes = ByteArray(0)

    override fun write(data: ByteArray) {
        var off = 0
        while (off < data.size) {
            val n = conn.bulkTransfer(epOut, data, off, data.size - off, WRITE_TIMEOUT_MS)
            if (n < 0) throw IOException("bulkTransfer(OUT) 실패")
            off += n
        }
    }

    override fun read(buf: ByteArray): Int {
        if (closed) return -1
        // bulkTransfer 는 타임아웃과 오류를 모두 -1 로 돌려주므로 걸린 시간으로 구분한다.
        // 타임아웃이면 READ_TIMEOUT_MS 를 다 채우고, 오류(장치 분리, 다른 앱이 claimInterface(force) 로
        // 인터페이스를 가져감 등)면 곧바로 돌아온다.
        val start = SystemClock.elapsedRealtime()
        val n = conn.bulkTransfer(epIn, buf, buf.size, READ_TIMEOUT_MS)
        if (closed) return -1
        if (n < 0 && SystemClock.elapsedRealtime() - start < READ_TIMEOUT_MS / 4) {
            if (++fastFailures >= MAX_FAST_FAILURES) {
                throw IOException("bulkTransfer(IN) 연속 실패 (장치 분리 또는 다른 앱이 인터페이스를 가져감)")
            }
            SystemClock.sleep(10)
        } else {
            fastFailures = 0
        }
        return maxOf(n, 0)
    }

    override fun close() {
        if (closed) return
        closed = true
        // DTR=0: 펌웨어 CDC 채널이 "DTE 없음"을 보고 채널을 닫는다 (libconn/cdc_connection.c)
        conn.controlTransfer(REQ_TYPE_CLASS_IF_OUT, SET_CONTROL_LINE_STATE, 0, ctrlIf.id, null, 0, 200)
        conn.releaseInterface(dataIf)
        conn.releaseInterface(ctrlIf)
        conn.close()
    }

    companion object {
        private const val REQ_TYPE_CLASS_IF_OUT = 0x21 // host→device | class | interface
        private const val SET_CONTROL_LINE_STATE = 0x22 // CDC PSTN 요청
        private const val READ_TIMEOUT_MS = 200
        private const val WRITE_TIMEOUT_MS = 1000
        private const val MAX_FAST_FAILURES = 5

        @Throws(IOException::class)
        fun open(usbManager: UsbManager, device: UsbDevice, log: (String) -> Unit): HostLink {
            // IOIO-OTG 의 CDC 구성: 인터페이스 0 = Communication(인터럽트 IN 1개), 1 = Data(bulk IN/OUT)
            if (device.interfaceCount != 2) throw IOException("인터페이스 ${device.interfaceCount}개 (CDC 는 2개 기대)")
            val ctrlIf = device.getInterface(0)
            val dataIf = device.getInterface(1)
            var epIn: UsbEndpoint? = null
            var epOut: UsbEndpoint? = null
            for (i in 0 until dataIf.endpointCount) {
                val ep = dataIf.getEndpoint(i)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (ep.direction == UsbConstants.USB_DIR_IN) epIn = ep else epOut = ep
            }
            if (epIn == null || epOut == null) throw IOException("bulk IN/OUT 엔드포인트를 찾지 못함")

            log("openDevice(${device.deviceName}) — system_server 가 권한 확인 후 fd 를 넘겨줌")
            val conn = usbManager.openDevice(device)
                ?: throw IOException("openDevice() == null (권한 없음 또는 장치 사라짐)")
            log("  fd=${conn.fileDescriptor}, serial=${safeSerial(conn)}")
            conn.rawDescriptors?.let { raw ->
                log("  rawDescriptors ${raw.size}B:")
                UsbDump.describeRawDescriptors(raw).forEach { log("    $it") }
            }

            // force=true: 커널 드라이버(cdc_acm 등)가 잡고 있으면 떼어 낸다
            if (!conn.claimInterface(ctrlIf, true) || !conn.claimInterface(dataIf, true)) {
                conn.close()
                throw IOException("claimInterface 실패")
            }
            log("claimInterface(0, 1) OK  epIn=0x%02X epOut=0x%02X maxPacket=%d"
                .format(epIn.address, epOut.address, epIn.maxPacketSize))

            // DTR=1 → 펌웨어 CHANNEL_WAIT_DTE → OPEN → 곧바로 ESTABLISH_CONNECTION 을 보낸다
            val r = conn.controlTransfer(REQ_TYPE_CLASS_IF_OUT, SET_CONTROL_LINE_STATE, 0x01, ctrlIf.id, null, 0, 1000)
            log("controlTransfer(SET_CONTROL_LINE_STATE, DTR=1) = $r")
            if (r < 0) {
                conn.releaseInterface(dataIf); conn.releaseInterface(ctrlIf); conn.close()
                throw IOException("DTR 설정 실패")
            }
            return HostLink(conn, ctrlIf, dataIf, epIn, epOut)
        }

        private fun safeSerial(conn: UsbDeviceConnection) =
            try { conn.serial } catch (e: Exception) { "(${e.javaClass.simpleName})" }
    }
}

// ---------------------------------------------------------------------------------------------
// Accessory 모드: IOIO = USB host, Android = USB device(accessory 기능)
//   UsbManager.openAccessory() → UsbService.openAccessory() → UsbDeviceManager.openAccessory()
//   → /dev/usb_accessory (커널 f_accessory) 의 fd. read/write 가 곧 bulk OUT/IN 이다.
// ---------------------------------------------------------------------------------------------
class AccessoryLink private constructor(
    private val pfd: ParcelFileDescriptor,
    override val initialBytes: ByteArray,
) : IoioLink {
    private val input = FileInputStream(pfd.fileDescriptor)
    private val output = FileOutputStream(pfd.fileDescriptor)
    @Volatile private var closed = false

    override val name = "Accessory(AOA)"

    // f_accessory 는 IOIO 가 보낸 USB 전송 하나를 read 하나로 돌려준다.
    // 버퍼가 전송보다 작으면 나머지가 버려질 수 있어 넉넉하게 잡는다.
    override val readBufferSize = 16 * 1024

    override fun write(data: ByteArray) = output.write(data)

    override fun read(buf: ByteArray): Int = if (closed) -1 else input.read(buf)

    override fun close() {
        if (closed) return
        closed = true
        try { pfd.close() } catch (_: IOException) {}
    }

    companion object {
        private const val HANDSHAKE_TIMEOUT_MS = 3000L

        /**
         * "soft-open" 핸드셰이크 (IOIOLib AccessoryConnectionBootstrap.waitForHandshake 와 동일):
         *   앱 → IOIO : 0x00 (아무 바이트)
         *   IOIO → 앱 : is_channel_open (1 = 열림 → 곧 ESTABLISH_CONNECTION, 0 = 아직 준비 안 됨)
         * 앱이 이전에 걸어 둔 read 가 커널에 남아 있으면 IOIO 의 응답을 그 read 가 가져가 버려
         * 여기서 영원히 기다린다 (AOSP issue 20545). 그래서 3초 watchdog 으로 fd 를 닫는다.
         */
        @Throws(IOException::class)
        fun open(usbManager: UsbManager, accessory: UsbAccessory, log: (String) -> Unit): AccessoryLink {
            log("openAccessory($accessory)")
            // openDevice() 는 실패를 null 로 알리지만, openAccessory() 는 그 사이 accessory 가 분리되면
            // system_server 의 IllegalArgumentException/SecurityException 이 그대로 넘어온다.
            val pfd = try {
                usbManager.openAccessory(accessory)
            } catch (e: RuntimeException) {
                throw IOException("openAccessory() 실패: $e", e)
            } ?: throw IOException("openAccessory() == null (권한 없음 또는 accessory 모드 아님)")
            val input = FileInputStream(pfd.fileDescriptor)
            val output = FileOutputStream(pfd.fileDescriptor)

            val done = java.util.concurrent.atomic.AtomicBoolean(false)
            val watchdog = Thread({
                try {
                    Thread.sleep(HANDSHAKE_TIMEOUT_MS)
                    if (!done.get()) {
                        log("핸드셰이크 ${HANDSHAKE_TIMEOUT_MS}ms 무응답 → fd close (재부착이 필요할 수 있음)")
                        try { pfd.close() } catch (_: IOException) {}
                    }
                } catch (_: InterruptedException) {}
            }, "AOA-handshake-watchdog").apply { isDaemon = true; start() }

            try {
                val buf = ByteArray(16 * 1024)
                repeat(5) { attempt ->
                    log("→ handshake 0x00 (시도 ${attempt + 1})")
                    output.write(0x00)
                    val n = input.read(buf)
                    if (n <= 0) throw IOException("핸드셰이크 중 EOF")
                    log("← handshake [${Hex.of(buf, 0, n)}]")
                    if (buf[0].toInt() == 1) {
                        done.set(true)
                        watchdog.interrupt()
                        return AccessoryLink(pfd, buf.copyOfRange(1, n))
                    }
                    // 0: IOIO 앱 계층이 아직 채널을 열지 않았다 → IOIO 는 다시 CHANNEL_INIT 으로 돌아가 다음 바이트를 기다린다
                    Thread.sleep(100)
                }
                throw IOException("IOIO 가 채널을 열지 않음")
            } catch (e: Exception) {
                done.set(true)
                watchdog.interrupt()
                try { pfd.close() } catch (_: IOException) {}
                throw if (e is IOException) e else IOException(e)
            }
        }
    }
}
