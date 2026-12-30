# IOIOFunctionTester - Requirement Document

IOIO-OTG 보드의 다양한 하드웨어 기능을 개별적으로 테스트할 수 있는 Android 앱.

## 1. 개요

| 항목 | 내용 |
|------|------|
| 모듈명 | IOIOFunctionTester |
| 경로 | `applications/IOIOFunctionTester/` |
| 언어 | Kotlin |
| 최소 SDK | 21 (Android 5.0) |
| 대상 SDK | 34 (Android 14) |
| UI 구조 | SingleActivity + ViewPager2 + TabLayout (8탭) |

## 2. 폴더 구조

```
applications/IOIOFunctionTester/
├── build.gradle.kts
├── requirement.md
└── src/main/
    ├── AndroidManifest.xml
    ├── java/ioio/examples/functiontester/
    │   ├── MainActivity.kt                 # IOIOActivity 상속, IOIO 연결 관리
    │   ├── TabPagerAdapter.kt              # ViewPager2 어댑터
    │   ├── IOIOViewModel.kt                # SharedViewModel (IOIO 인스턴스/상태 공유)
    │   └── fragments/
    │       ├── InfoFragment.kt             # 연결 상태, 보드 정보
    │       ├── DigitalIOFragment.kt        # 디지털 입출력
    │       ├── AnalogInputFragment.kt      # 아날로그 입력
    │       ├── PwmFragment.kt              # PWM 출력
    │       ├── UartFragment.kt             # UART 시리얼 통신
    │       ├── SpiFragment.kt              # SPI 통신
    │       ├── I2cFragment.kt              # I2C (TWI) 통신
    │       └── CapSenseFragment.kt         # 정전용량 센싱
    └── res/
        ├── layout/
        │   ├── activity_main.xml           # TabLayout + ViewPager2
        │   ├── fragment_info.xml
        │   ├── fragment_digital_io.xml
        │   ├── fragment_analog.xml
        │   ├── fragment_pwm.xml
        │   ├── fragment_uart.xml
        │   ├── fragment_spi.xml
        │   ├── fragment_i2c.xml
        │   └── fragment_capsense.xml
        ├── values/
        │   └── strings.xml
        └── xml/
            ├── accessory_filter.xml        # USB Accessory 필터
            └── device_filter.xml           # USB Device 필터
```

## 3. 아키텍처

### 3.1 IOIO 연결 관리

```
MainActivity (IOIOActivity)
    ├── BaseIOIOLooper        # IOIO 연결/해제 콜백
    │   ├── setup()           → IOIOViewModel에 IOIO 인스턴스 전달
    │   ├── loop()            → 100ms 주기 유지
    │   └── disconnected()    → IOIOViewModel 상태 초기화
    │
    └── IOIOViewModel (SharedViewModel)
        ├── ioio: LiveData<IOIO?>       # IOIO 인스턴스 참조
        ├── connected: LiveData<Boolean> # 연결 상태
        ├── boardInfo: LiveData<String>  # 보드 버전 정보
        └── logMessages: LiveData<String># 전역 로그
```

### 3.2 Fragment 공통 패턴

모든 기능 탭(Fragment)은 동일한 동작 패턴을 따름:

1. 사용자가 핀 번호 및 설정값 입력
2. **Start** 버튼 → IOIO API로 해당 핀/기능 open
3. 실시간 값 읽기/쓰기 (별도 Thread loop, 100ms 주기)
4. **Stop** 버튼 → 핀 close 및 리소스 정리
5. 로그 영역에 동작 결과/에러 표시
6. IOIO 연결이 끊기면 자동으로 닫고 Start 가능 상태로 초기화
7. SPI/I2C 전송은 백그라운드 Thread에서 실행 (전송 중에는 전송 버튼 비활성화)

### 3.3 빌드 의존성

```kotlin
dependencies {
    implementation(project(":IOIOLibAndroidBluetooth"))
    implementation(project(":IOIOLibAndroidAccessory"))
    implementation(project(":IOIOLibAndroidDevice"))

    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.fragment:fragment-ktx:1.6.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.7.0")
}
```

## 4. 탭별 기능 상세

### 4.1 Info 탭

| 항목 | 설명 |
|------|------|
| 파일 | `InfoFragment.kt` / `fragment_info.xml` |
| 기능 | IOIO 연결 상태 표시, 보드 버전 정보 표시 |
| 표시 정보 | IOIOLib 버전, Application Firmware 버전, Bootloader 버전, Hardware 버전 |
| 동작 | ViewModel의 LiveData를 observe하여 자동 갱신 |
| 추가 | 전역 로그 메시지 표시 영역 |

### 4.2 Digital I/O 탭

| 항목 | 설명 |
|------|------|
| 파일 | `DigitalIOFragment.kt` / `fragment_digital_io.xml` |
| 기능 | 디지털 핀 입력 읽기 / 출력 쓰기 |
| 설정 | 핀 번호(EditText), 모드 선택(RadioGroup) |
| 입력 모드 | FLOATING, PULL_UP, PULL_DOWN - 실시간 HIGH/LOW 읽기 |
| 출력 모드 | HIGH/LOW 버튼으로 수동 제어 |
| IOIO API | `openDigitalInput(pin, mode)`, `openDigitalOutput(pin, startValue)` |
| 읽기 주기 | 100ms (Thread loop) |

### 4.3 Analog Input 탭

| 항목 | 설명 |
|------|------|
| 파일 | `AnalogInputFragment.kt` / `fragment_analog.xml` |
| 기능 | 아날로그 핀 전압 실시간 읽기 |
| 설정 | 핀 번호 (기본값: 31) |
| 표시 | 전압(V), 비율(0.0~1.0), ProgressBar 시각화 |
| IOIO API | `openAnalogInput(pin)` → `getVoltage()`, `read()` |
| 읽기 주기 | 100ms (Thread loop) |

### 4.4 PWM 탭

| 항목 | 설명 |
|------|------|
| 파일 | `PwmFragment.kt` / `fragment_pwm.xml` |
| 기능 | PWM 출력 제어 |
| 설정 | 핀 번호, 주파수(Hz, 기본 1000) |
| 제어 | SeekBar로 듀티사이클 0~100% 실시간 조절 (0.1% 단위) |
| IOIO API | `openPwmOutput(pin, freqHz)` → `setDutyCycle(float)` |

### 4.5 UART 탭

| 항목 | 설명 |
|------|------|
| 파일 | `UartFragment.kt` / `fragment_uart.xml` |
| 기능 | UART 시리얼 데이터 송수신 |
| 설정 | RX 핀, TX 핀, Baud rate(기본 9600), Parity(Spinner), StopBits(Spinner) |
| Parity 옵션 | NONE, EVEN, ODD |
| StopBits 옵션 | ONE, TWO |
| 송신 | Hex 문자열(예: `0A1BFF`) 또는 일반 텍스트 자동 판별 |
| 수신 | 백그라운드 Thread에서 InputStream 폴링, Hex로 콘솔 출력 |
| IOIO API | `openUart(rx, tx, baud, parity, stopbits)` → `inputStream` / `outputStream` |

### 4.6 SPI 탭

| 항목 | 설명 |
|------|------|
| 파일 | `SpiFragment.kt` / `fragment_spi.xml` |
| 기능 | SPI 마스터 데이터 송수신 |
| 설정 | MISO 핀, MOSI 핀, CLK 핀, SS 핀, Rate(Spinner) |
| Rate 옵션 | RATE_31K ~ RATE_8M (25단계) |
| 송수신 | Hex 데이터 입력 후 Send → `writeRead()` 호출, 응답 Hex로 표시 (입력 최대 32바이트, 송수신 합계 64바이트 제한) |
| IOIO API | `openSpiMaster(miso, mosi, clk, ss, rate)` → `writeRead(writeData, writeSize, totalSize, response, responseSize)` |

### 4.7 I2C (TWI) 탭

| 항목 | 설명 |
|------|------|
| 파일 | `I2cFragment.kt` / `fragment_i2c.xml` |
| 기능 | I2C 마스터 Read/Write |
| 설정 | TWI 번호(0~2), Rate(Spinner), SMBus 모드(CheckBox), 슬레이브 주소(Hex) |
| Rate 옵션 | RATE_100KHz, RATE_400KHz, RATE_1MHz |
| Write | Hex 데이터 입력 → 전송, ACK 결과 표시 |
| Read | 읽기 바이트 수 지정 → 수신 데이터 Hex로 표시 |
| IOIO API | `openTwiMaster(twiNum, rate, smbus)` → `writeRead(addr, tenBitAddr, writeData, writeSize, readData, readSize)` |

### 4.8 CapSense 탭

| 항목 | 설명 |
|------|------|
| 파일 | `CapSenseFragment.kt` / `fragment_capsense.xml` |
| 기능 | 정전용량(Capacitive) 센싱 |
| 설정 | 핀 번호 (기본값: 31, 아날로그 지원 핀 31~46만 가능), 필터 계수(기본 0.05) |
| 표시 | 정전용량 값(pF), ProgressBar 시각화 |
| IOIO API | `openCapSense(pin, filterCoef)` → `read()` |
| 읽기 주기 | 100ms (Thread loop) |

## 5. 빌드 및 실행

### 5.1 빌드

```bash
ANDROID_HOME=~/Android/Sdk ./gradlew :IOIOFunctionTester:assembleDebug
```

출력: `applications/IOIOFunctionTester/build/outputs/apk/debug/IOIOFunctionTester-debug.apk`

### 5.2 설치

```bash
adb install -r applications/IOIOFunctionTester/build/outputs/apk/debug/IOIOFunctionTester-debug.apk
```

### 5.3 IOIO 연결 방식

| 방식 | 설명 |
|------|------|
| USB Accessory | AOA 프로토콜 (accessory_filter.xml) |
| USB Device | 직접 USB 연결 (device_filter.xml, VID=6991, PID=8) |
| Bluetooth | IOIOLibAndroidBluetooth를 통한 SPP 연결 |

IOIO 보드 없이도 앱 설치/실행 가능 (연결 대기 상태로 유지됨).

## 6. 수정된 기존 파일

| 파일 | 변경 내용 |
|------|----------|
| `settings.gradle.kts` | `androidApplications` 리스트에 `"IOIOFunctionTester"` 추가 |
