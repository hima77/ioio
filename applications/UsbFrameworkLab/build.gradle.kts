// UsbFrameworkLab: Android USB 프레임워크 학습용 예제.
// IOIOLib 를 쓰지 않고 android.hardware.usb API 만으로 IOIO-OTG 와 통신한다.
// 실습 가이드: ~/ssd_work/android_works/docs/ioio/08_usb_framework_lab.md
plugins {
    id("com.android.application")
}

android {
    namespace = "ioio.examples.usblab"

    defaultConfig {
        minSdk = 21
        compileSdk = 34
        targetSdk = 34

        versionCode = getGitCommitCount()
        versionName = getTag()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// 앱 런타임 의존성은 의도적으로 없다 (IOIOLib, AndroidX 모두 미사용).

dependencies {
    // JVM 단위 테스트(파서/명령 인코딩)만. 하드웨어 없이 ./gradlew :UsbFrameworkLab:testDebugUnitTest
    testImplementation("junit:junit:4.13.2")
}
