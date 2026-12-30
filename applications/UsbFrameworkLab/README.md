# UsbFrameworkLab

Android USB 프레임워크 학습용 예제 앱. IOIOLib 없이 `android.hardware.usb` API 만으로 IOIO-OTG 와 통신하면서,
attach 인텐트 → 권한 → open → 전송 → detach 각 단계를 화면과 logcat(`UsbLab`)에 남긴다.

- Host 모드: 폰(OTG host) ↔ IOIO-OTG(CDC, 1B4F:0008) — `HostLink`
- Accessory 모드: IOIO(host) ↔ 폰(AOA accessory) — `AccessoryLink`

```bash
./gradlew :UsbFrameworkLab:assembleDebug
./gradlew :UsbFrameworkLab:testDebugUnitTest   # 프로토콜 인코딩/파서 테스트
```

실습 가이드: `~/ssd_work/android_works/docs/ioio/08_usb_framework_lab.md`
