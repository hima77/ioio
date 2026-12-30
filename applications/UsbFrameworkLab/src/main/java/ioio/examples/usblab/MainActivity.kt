package ioio.examples.usblab

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Android USB 프레임워크 실습 앱.
 *
 * IOIOLib 없이 UsbManager API 만으로 IOIO-OTG 와 연결해, 프레임워크의 각 단계
 * (attach 인텐트 → 권한 → open → 전송 → detach)를 로그로 보여준다.
 * 같은 로그가 logcat 태그 "UsbLab" 으로도 나가므로 system_server 로그와 나란히 볼 수 있다:
 *   adb logcat -s UsbLab UsbHostManager UsbDeviceManager UsbProfileGroupSettingsManager UsbUserPermissionManager
 *
 * 스레드 규칙: USB I/O 는 절대 UI 스레드에서 하지 않는다.
 *   - io (프로세스에 하나뿐인 단일 스레드 executor): 연결/명령/종료
 *   - IoioSession 의 reader 스레드: 수신
 *   - UI 스레드: 버튼, 브로드캐스트 수신, 로그 표시
 */
class MainActivity : Activity(), IoioSession.Listener {

    private lateinit var usbManager: UsbManager
    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var scrollView: ScrollView
    private lateinit var pinEdit: EditText

    private val main = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    // 아래 상태는 io 스레드에서만 바꾼다
    @Volatile private var session: IoioSession? = null
    private var ledConfigured = false
    private var ledOn = false
    private var watchedPin = -1

    // UI 스레드에서만 쓴다
    private var hostRetries = 0

    // ------------------------------------------------------------------------------------------
    // 생명주기
    // ------------------------------------------------------------------------------------------
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        statusView = findViewById(R.id.status)
        logView = findViewById(R.id.log)
        scrollView = findViewById(R.id.scroll)
        pinEdit = findViewById(R.id.pin)

        click(R.id.btnList) { listDevices() }
        click(R.id.btnHost) { hostRetries = 0; connectHost() }
        click(R.id.btnAccessory) { connectAccessory() }
        click(R.id.btnLed) { runIo { toggleLed() } }
        click(R.id.btnReset) { runIo { command("SOFT_RESET", IoioCmd.softReset()) } }
        click(R.id.btnClose) { runIo { session?.close() ?: log("연결된 세션 없음") } }
        click(R.id.btnWatch) { watchPin() }
        click(R.id.btnClear) { logView.text = "" }

        registerUsbReceiver()
        log("앱 시작 (API ${Build.VERSION.SDK_INT}, hasSystemFeature usb.host=${
            packageManager.hasSystemFeature("android.hardware.usb.host")}, usb.accessory=${
            packageManager.hasSystemFeature("android.hardware.usb.accessory")})")
        // 재생성된 경우 getIntent() 는 이미 처리한 옛 attach 인텐트다. 장치가 이미 빠졌을 수도 있으므로 무시한다.
        if (savedInstanceState == null) handleLaunchIntent(intent, "onCreate")
        else log("액티비티 재생성됨: 다시 연결하려면 연결 버튼을 누르세요")
    }

    /** singleTask 이므로, 실행 중에 attach 되면 새 액티비티 대신 여기로 온다. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent, "onNewIntent")
    }

    override fun onDestroy() {
        unregisterReceiver(usbReceiver)
        // io 는 액티비티끼리 공유하므로, 새 액티비티의 연결은 이 close 가 끝난 뒤에 실행된다
        runIo { session?.close() }
        super.onDestroy()
    }

    // ------------------------------------------------------------------------------------------
    // 1) attach 인텐트 — UsbProfileGroupSettingsManager.resolveActivity() 가 보낸 것
    // ------------------------------------------------------------------------------------------
    private fun handleLaunchIntent(intent: Intent?, from: String) {
        when (intent?.action) {
            UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                val device = intent.parcelable<UsbDevice>(UsbManager.EXTRA_DEVICE) ?: return
                log("[$from] 액티비티 인텐트 USB_DEVICE_ATTACHED (device_filter.xml 매칭)")
                UsbDump.describeDevice(device).forEach { log("  $it") }
                // 사용자가 attach 다이얼로그에서 이 앱을 골랐다면 이미 권한이 부여돼 있다
                // (UsbProfileGroupSettingsManager → UsbUserPermissionManager.grantDevicePermission)
                log("  hasPermission=${usbManager.hasPermission(device)}")
                if (isIoio(device)) { hostRetries = 0; connectHost(device) }
            }
            UsbManager.ACTION_USB_ACCESSORY_ATTACHED -> {
                val acc = intent.parcelable<UsbAccessory>(UsbManager.EXTRA_ACCESSORY) ?: return
                log("[$from] 액티비티 인텐트 USB_ACCESSORY_ATTACHED (accessory_filter.xml 매칭)")
                UsbDump.describeAccessory(acc).forEach { log("  $it") }
                log("  hasPermission=${usbManager.hasPermission(acc)}")
                connectAccessory(acc)
            }
            else -> {}
        }
    }

    // ------------------------------------------------------------------------------------------
    // 2) 동적 브로드캐스트 리시버
    // ------------------------------------------------------------------------------------------
    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                // Host 모드 attach 는 브로드캐스트 + 액티비티 둘 다 온다
                // (UsbProfileGroupSettingsManager.deviceAttached: sendBroadcastAsUser 후 resolveActivity)
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val d = intent.parcelable<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    log("[broadcast] USB_DEVICE_ATTACHED ${d?.deviceName} %04X:%04X".format(d?.vendorId ?: 0, d?.productId ?: 0))
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val d = intent.parcelable<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    log("[broadcast] USB_DEVICE_DETACHED ${d?.deviceName} (UsbHostManager.usbDeviceRemoved → UsbPermissionManager)")
                    if (d != null && isIoio(d)) runIo { session?.abort("장치 분리") }
                }
                // Accessory attach 는 브로드캐스트가 없다 (accessoryAttached 는 resolveActivity 만 함).
                // 등록은 해 두었지만 이 로그는 찍히지 않아야 정상이다.
                UsbManager.ACTION_USB_ACCESSORY_ATTACHED ->
                    log("[broadcast] USB_ACCESSORY_ATTACHED (예상 밖!)")
                UsbManager.ACTION_USB_ACCESSORY_DETACHED -> {
                    log("[broadcast] USB_ACCESSORY_DETACHED (UsbDeviceManager → UsbPermissionManager.usbAccessoryRemoved)")
                    runIo { session?.abort("accessory 분리") }
                }
                // sticky 브로드캐스트. Device(gadget) 쪽 상태: connected/configured/기능 목록
                ACTION_USB_STATE -> {
                    val ex = intent.extras
                    val kv = ex?.keySet()?.sorted()?.joinToString(" ") { k ->
                        @Suppress("DEPRECATION") "$k=${ex.get(k)}"
                    }
                    log("[broadcast] USB_STATE ${if (isInitialStickyBroadcast) "(sticky) " else ""}$kv")
                }
                // sticky. AOA 핸드셰이크 통계: uevent 시각, SEND_STRING 횟수, START 수신 여부, 종료 시각
                // (UsbDeviceManager.UsbHandler.broadcastUsbAccessoryHandshake)
                ACTION_USB_ACCESSORY_HANDSHAKE -> {
                    val ex = intent.extras
                    val kv = ex?.keySet()?.sorted()?.joinToString(" ") { k ->
                        @Suppress("DEPRECATION") "${k.substringAfterLast('.')}=${ex.get(k)}"
                    }
                    log("[broadcast] USB_ACCESSORY_HANDSHAKE ${if (isInitialStickyBroadcast) "(sticky) " else ""}$kv")
                }
                ACTION_USB_PERMISSION -> onPermissionResult(intent)
            }
        }
    }

    private fun registerUsbReceiver() {
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(UsbManager.ACTION_USB_ACCESSORY_ATTACHED)
            addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
            addAction(ACTION_USB_STATE)
            addAction(ACTION_USB_ACCESSORY_HANDSHAKE)
            addAction(ACTION_USB_PERMISSION)
        }
        // API 33+: 동적 리시버는 export 여부를 밝혀야 한다. 시스템 브로드캐스트와,
        // 이 앱의 PendingIntent 로 돌아오는 권한 결과는 NOT_EXPORTED 로도 받을 수 있다.
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbReceiver, filter)
        }
    }

    // ------------------------------------------------------------------------------------------
    // 3) 권한 — UsbManager.requestPermission → UsbService → UsbUserPermissionManager.requestPermission
    //    → (권한 없으면) SystemUI 의 UsbPermissionActivity 다이얼로그 → PendingIntent 로 결과 전달
    // ------------------------------------------------------------------------------------------
    private fun permissionIntent(): PendingIntent {
        // Android 14+: 가변(MUTABLE) PendingIntent 는 명시적 인텐트여야 한다 → setPackage.
        // 시스템이 EXTRA_DEVICE/EXTRA_PERMISSION_GRANTED 를 채워 넣어야 하므로 MUTABLE (API 31+).
        val i = Intent(ACTION_USB_PERMISSION).setPackage(packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(this, 0, i, flags)
    }

    private fun onPermissionResult(intent: Intent) {
        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
        val device = intent.parcelable<UsbDevice>(UsbManager.EXTRA_DEVICE)
        val acc = intent.parcelable<UsbAccessory>(UsbManager.EXTRA_ACCESSORY)
        log("[broadcast] 권한 결과 granted=$granted device=${device?.deviceName} accessory=${acc?.model}")
        if (!granted) {
            log("  거부됨. 다시 시도하려면 연결 버튼을 누르세요 (IOIOLib 은 이 경우 재부착 전까지 재요청 안 함)")
            return
        }
        when {
            device != null -> connectHost(device)
            acc != null -> connectAccessory(acc)
        }
    }

    // ------------------------------------------------------------------------------------------
    // 4) 연결
    // ------------------------------------------------------------------------------------------
    private fun listDevices() {
        val devices = usbManager.deviceList
        log("getDeviceList(): ${devices.size}개 (Host 모드에서 붙은 장치)")
        devices.values.forEach { d ->
            UsbDump.describeDevice(d).forEach { log("  $it") }
            log("    hasPermission=${usbManager.hasPermission(d)}")
        }
        val accs = usbManager.accessoryList
        log("getAccessoryList(): ${accs?.size ?: 0}개 (Accessory 모드일 때 최대 1개)")
        accs?.forEach { a ->
            UsbDump.describeAccessory(a).forEach { log("  $it") }
            log("    hasPermission=${usbManager.hasPermission(a)}")
        }
    }

    private fun connectHost(target: UsbDevice? = null) {
        val device = target ?: usbManager.deviceList.values.firstOrNull { isIoio(it) }
        if (device == null) {
            log("IOIO-OTG(1B4F:0008) 가 deviceList 에 없음. 폰 쪽에 OTG 어댑터를 꽂았는지(폰=host) 확인하세요.")
            return
        }
        if (!usbManager.hasPermission(device)) {
            log("requestPermission(${device.deviceName}) → 시스템 다이얼로그 대기")
            usbManager.requestPermission(device, permissionIntent())
            return
        }
        runIo {
            if (session?.isOpen == true) { log("이미 연결됨 (${session?.transport})"); return@runIo }
            try {
                startSession(HostLink.open(usbManager, device, ::log))
            } catch (e: IOException) {
                log("Host 연결 실패: ${e.message}")
            }
        }
    }

    private fun connectAccessory(target: UsbAccessory? = null) {
        val acc = target ?: usbManager.accessoryList?.firstOrNull()
        if (acc == null) {
            log("accessoryList 비어 있음. IOIO 쪽에 OTG 케이블을 꽂고(IOIO=host) 외부 전원을 넣었는지 확인하세요.")
            return
        }
        if (!usbManager.hasPermission(acc)) {
            log("requestPermission($acc) → 시스템 다이얼로그 대기")
            usbManager.requestPermission(acc, permissionIntent())
            return
        }
        runIo {
            if (session?.isOpen == true) { log("이미 연결됨 (${session?.transport})"); return@runIo }
            try {
                startSession(AccessoryLink.open(usbManager, acc, ::log))
            } catch (e: IOException) {
                log("Accessory 연결 실패: ${e.message}")
            }
        }
    }

    /** io 스레드에서 호출 */
    private fun startSession(link: IoioLink) {
        ledConfigured = false
        ledOn = false
        watchedPin = -1
        val s = IoioSession(link, ::log, this)
        session = s
        setStatus("연결됨: ${link.name} — ESTABLISH_CONNECTION 대기")
        s.start()
        main.postDelayed({
            if (s.isOpen && !s.established) runIo { s.abort("ESTABLISH_CONNECTION 을 ${ESTABLISH_TIMEOUT_MS}ms 안에 받지 못함") }
        }, ESTABLISH_TIMEOUT_MS)
    }

    // ------------------------------------------------------------------------------------------
    // 5) IOIO 명령 (모두 io 스레드)
    // ------------------------------------------------------------------------------------------
    private fun command(label: String, bytes: ByteArray) {
        val s = session
        if (s == null || !s.isOpen) { log("연결된 세션 없음"); return }
        try {
            s.send(label, bytes)
        } catch (e: IOException) {
            log("$label 전송 실패: ${e.message}")
        }
    }

    private fun toggleLed() {
        // 핀 0 = STAT LED, active low, 펌웨어가 항상 open-drain 으로 강제
        if (!ledConfigured) {
            command("SET_PIN_DIGITAL_OUT(pin0, high=off, open-drain)", IoioCmd.setPinDigitalOut(LED_PIN, true, true))
            ledConfigured = true
        }
        ledOn = !ledOn
        command("SET_DIGITAL_OUT_LEVEL(pin0, ${if (ledOn) "low=ON" else "high=OFF"})",
            IoioCmd.setDigitalOutLevel(LED_PIN, !ledOn))
    }

    private fun watchPin() {
        val pin = pinEdit.text.toString().toIntOrNull()
        if (pin == null || pin !in 1 until IoioCmd.NUM_PINS_OTG) {
            log("입력 핀은 1..${IoioCmd.NUM_PINS_OTG - 1} (0 은 LED)")
            return
        }
        runIo {
            if (watchedPin >= 0 && watchedPin != pin) {
                command("SET_CHANGE_NOTIFY(pin$watchedPin, off)", IoioCmd.setChangeNotify(watchedPin, false))
            }
            watchedPin = pin
            command("SET_PIN_DIGITAL_IN(pin$pin, pull-up)", IoioCmd.setPinDigitalIn(pin, 1))
            command("SET_CHANGE_NOTIFY(pin$pin, on)", IoioCmd.setChangeNotify(pin, true))
            log("  핀 $pin 을 GND 에 붙였다 떼면 REPORT_DIGITAL_IN_STATUS 가 옵니다")
        }
    }

    // ------------------------------------------------------------------------------------------
    // IoioSession.Listener (reader 스레드에서 호출됨)
    // ------------------------------------------------------------------------------------------
    override fun onMessage(session: IoioSession, msg: IoioMessage) {
        when (msg) {
            is IoioMessage.Establish -> {
                main.post { hostRetries = 0 }
                setStatus("연결됨: ${session.transport}  HW=${msg.hardware} BL=${msg.bootloader} FW=${msg.firmware}")
                // 인터페이스 협상 예시: 이 앱이 쓰는 명령은 IOIO0003 에 모두 있다
                runIo { command("CHECK_INTERFACE(IOIO0003)", IoioCmd.checkInterface("IOIO0003")) }
            }
            is IoioMessage.CheckInterfaceResponse ->
                log("  펌웨어가 IOIO0003 을 ${if (msg.supported) "지원함 → 명령 사용 가능" else "지원하지 않음!"}")
            is IoioMessage.DigitalIn ->
                main.post { statusView.text = "${statusView.text.lines().first()}\n핀 ${msg.pin} = ${if (msg.level) "HIGH" else "LOW"}" }
            is IoioMessage.SoftReset ->
                runIo { ledConfigured = false; ledOn = false; watchedPin = -1; log("  soft reset: 핀 설정이 모두 초기화됨") }
            else -> {}
        }
    }

    override fun onEnded(session: IoioSession) {
        runIo { if (this.session === session) this.session = null }
        setStatus("미연결 (직전: ${session.transport})")
        if (!session.established && !session.closeRequested) main.postDelayed(::retryHost, RETRY_DELAY_MS)
    }

    /**
     * 다른 앱(예: IOIOLib 앱)도 attach 를 받아 같은 장치를 열면, 그 앱이 닫으면서 DTR=0 을 보내 우리 채널까지 닫힌다.
     * 그 앱이 백그라운드로 물러난 뒤 다시 열면 되므로, 통신을 시작하지 못한 경우에만 몇 번 재시도한다.
     */
    private fun retryHost() {
        if (isDestroyed || usbManager.deviceList.values.none { isIoio(it) }) return
        if (hostRetries >= MAX_HOST_RETRIES) {
            log("재시도 ${MAX_HOST_RETRIES}회 실패. IOIO 를 쓰는 다른 앱을 종료하고 연결 버튼을 누르세요")
            return
        }
        hostRetries++
        log("Host 재연결 시도 $hostRetries/$MAX_HOST_RETRIES")
        connectHost()
    }

    // ------------------------------------------------------------------------------------------
    // 유틸
    // ------------------------------------------------------------------------------------------
    private fun runIo(task: () -> Unit) = io.execute(task)

    private fun isIoio(d: UsbDevice) = d.vendorId == IOIO_VID && d.productId == IOIO_PID

    private fun click(id: Int, action: (View) -> Unit) = findViewById<Button>(id).setOnClickListener(action)

    private fun setStatus(text: String) = main.post { statusView.text = text }

    /** 어느 스레드에서 불러도 된다. logcat 과 화면에 같이 남긴다. */
    private fun log(msg: String) {
        Log.i(TAG, msg)
        val line = "${timeFmt.format(Date())} $msg\n"
        main.post {
            if (logView.length() > MAX_LOG_CHARS) {
                logView.text = logView.text.subSequence(logView.length() - MAX_LOG_CHARS / 2, logView.length())
            }
            logView.append(line)
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    @Suppress("DEPRECATION")
    private inline fun <reified T : Parcelable> Intent.parcelable(key: String): T? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(key, T::class.java) else getParcelableExtra(key)

    companion object {
        private const val TAG = "UsbLab"

        /** 액티비티가 바뀌어도 이전 세션 close → 새 세션 open 순서가 지켜지도록 프로세스에서 하나만 쓴다. */
        private val io: ExecutorService =
            Executors.newSingleThreadExecutor { r -> Thread(r, "usb-io").apply { isDaemon = true } }

        private const val ACTION_USB_PERMISSION = "ioio.examples.usblab.USB_PERMISSION"

        /** UsbManager.ACTION_USB_STATE (@hide 상수지만 sticky 브로드캐스트는 앱도 받을 수 있다) */
        private const val ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE"
        /** UsbManager.ACTION_USB_ACCESSORY_HANDSHAKE (@SystemApi 상수, 브로드캐스트 수신 권한은 없음) */
        private const val ACTION_USB_ACCESSORY_HANDSHAKE = "android.hardware.usb.action.USB_ACCESSORY_HANDSHAKE"
        private const val IOIO_VID = 0x1B4F
        private const val IOIO_PID = 0x0008
        private const val LED_PIN = 0
        private const val MAX_LOG_CHARS = 200_000
        private const val ESTABLISH_TIMEOUT_MS = 3000L
        private const val RETRY_DELAY_MS = 1000L
        private const val MAX_HOST_RETRIES = 3
    }
}
