package ioio.examples.usblab

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 링크 하나 위에서 IOIO 와 대화하는 세션: 수신 스레드 + 파서 + 송신 + 종료 절차.
 * IOIOLib 의 IOIOImpl/IOIOProtocol 을 극단적으로 줄인 형태.
 */
class IoioSession(
    private val link: IoioLink,
    private val log: (String) -> Unit,
    private val listener: Listener,
) {
    interface Listener {
        fun onMessage(session: IoioSession, msg: IoioMessage)
        fun onEnded(session: IoioSession)
    }

    private val ended = AtomicBoolean(false)
    @Volatile private var stopReading = false
    private val softCloseEcho = CountDownLatch(1)
    private val writeLock = Any()
    private val parser = IoioParser(::dispatch)
    private val reader = Thread(::readLoop, "IOIO-reader").apply { isDaemon = true }

    val transport: String get() = link.name
    val isOpen: Boolean get() = !ended.get()

    /** ESTABLISH_CONNECTION 을 받았는지. 받기 전에는 펌웨어가 명령을 처리하지 않는다. */
    @Volatile var established = false
        private set

    /** close() 로 정상 종료를 요청했는지 (오류로 끝난 것과 구분). */
    @Volatile var closeRequested = false
        private set

    fun start() {
        if (link.initialBytes.isNotEmpty()) {
            log("← (핸드셰이크와 함께 온) ${link.initialBytes.size}B [${Hex.of(link.initialBytes)}]")
            parser.feed(link.initialBytes, 0, link.initialBytes.size)
        }
        reader.start()
    }

    @Throws(IOException::class)
    fun send(label: String, bytes: ByteArray) {
        if (ended.get()) throw IOException("세션이 이미 종료됨")
        log("→ $label  [${Hex.of(bytes)}]")
        try {
            synchronized(writeLock) { link.write(bytes) }
        } catch (e: IOException) {
            finish("전송 실패") // 보드가 받지 않는 링크를 "연결됨"으로 남겨 두지 않는다
            throw e
        }
    }

    private fun readLoop() {
        val buf = ByteArray(link.readBufferSize)
        try {
            while (!stopReading) {
                val n = link.read(buf)
                if (n < 0) {
                    if (!stopReading) log("← 입력 끝 (EOF / 링크 닫힘)")
                    break
                }
                if (n > 0) {
                    log("← RAW ${n}B [${Hex.of(buf, 0, n)}]")
                    parser.feed(buf, 0, n)
                }
            }
        } catch (e: IOException) {
            if (!stopReading) log("읽기 오류: ${e.message}")
        } finally {
            finish("수신 스레드 종료")
        }
    }

    private fun dispatch(msg: IoioMessage) {
        log("  ⇒ $msg")
        if (msg is IoioMessage.Establish) established = true
        if (msg is IoioMessage.SoftClose) {
            softCloseEcho.countDown()
            // 핵심: 에코를 받은 뒤에는 read 를 다시 걸지 않는다.
            // Accessory 모드에서 미완료 read 를 남긴 채 fd 를 닫으면 다음 연결의 핸드셰이크 응답을
            // 그 read 가 가로챈다 (AccessoryLink 주석 참고).
            stopReading = true
        }
        listener.onMessage(this, msg)
    }

    /** 정상 종료: SOFT_CLOSE → IOIO 에코 대기 → 링크 닫기. UI 스레드가 아닌 곳에서 호출할 것. */
    fun close() {
        closeRequested = true
        if (ended.get()) return
        try {
            send("SOFT_CLOSE", IoioCmd.softClose())
            if (!softCloseEcho.await(1500, TimeUnit.MILLISECONDS)) log("SOFT_CLOSE 에코 없음 → 강제로 닫음")
        } catch (e: IOException) {
            log("SOFT_CLOSE 전송 실패: ${e.message}")
        } catch (_: InterruptedException) {
        }
        finish("close()")
    }

    /** 물리적 분리 등 — 프로토콜 절차 없이 즉시 닫는다. */
    fun abort(reason: String) = finish(reason)

    private fun finish(reason: String) {
        if (!ended.compareAndSet(false, true)) return
        stopReading = true
        // Host 모드: 다른 스레드가 bulkTransfer 중일 때 UsbDeviceConnection.close() 를 부르지 않도록
        // 수신 스레드가 (최대 read 타임아웃 200ms 안에) 빠져나오기를 기다린다.
        // Accessory 모드: read 가 블록돼 있으면 안 풀리므로 잠깐만 기다리고 fd 를 닫는다.
        if (Thread.currentThread() !== reader && reader.isAlive) {
            try { reader.join(400) } catch (_: InterruptedException) {}
        }
        log("링크 닫음: $reason")
        link.close()
        listener.onEnded(this)
    }
}
