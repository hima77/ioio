package ioio.examples.usblab

import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice

/** 프레임워크가 넘겨준 USB 객체/디스크립터를 사람이 읽을 수 있게 출력. */
object UsbDump {

    /** UsbDevice 는 UsbHostManager.usbDeviceAdded() 에서 디스크립터를 파싱해 만든 객체다. */
    fun describeDevice(d: UsbDevice): List<String> {
        val out = ArrayList<String>()
        out += "UsbDevice ${d.deviceName}  id=${d.deviceId}"
        out += "  VID:PID=%04X:%04X class=%d/%d/%d".format(
            d.vendorId, d.productId, d.deviceClass, d.deviceSubclass, d.deviceProtocol)
        out += "  manufacturer='${d.manufacturerName}' product='${d.productName}' version=${
            if (android.os.Build.VERSION.SDK_INT >= 23) d.version else "?"}"
        out += "  configurations=${d.configurationCount} interfaces=${d.interfaceCount}"
        for (i in 0 until d.interfaceCount) {
            val itf = d.getInterface(i)
            out += "  IF#${itf.id} alt=${itf.alternateSetting} class=${className(itf.interfaceClass)}" +
                "(${itf.interfaceClass}/${itf.interfaceSubclass}/${itf.interfaceProtocol}) eps=${itf.endpointCount}"
            for (e in 0 until itf.endpointCount) {
                val ep = itf.getEndpoint(e)
                out += "    EP 0x%02X %s %s maxPacket=%d interval=%d".format(
                    ep.address,
                    if (ep.direction == UsbConstants.USB_DIR_IN) "IN " else "OUT",
                    xferName(ep.type), ep.maxPacketSize, ep.interval)
            }
        }
        return out
    }

    /** UsbAccessory 의 문자열은 IOIO 펌웨어가 AOA 요청 52(SEND_STRING)로 보낸 것이다. */
    fun describeAccessory(a: UsbAccessory): List<String> = listOf(
        "UsbAccessory",
        "  manufacturer='${a.manufacturer}' model='${a.model}'",
        "  description='${a.description}' version='${a.version}'",
        "  uri='${a.uri}'",
    )

    /** UsbDeviceConnection.getRawDescriptors(): 장치 디스크립터 + 현재 구성 디스크립터 묶음. */
    fun describeRawDescriptors(raw: ByteArray): List<String> {
        val out = ArrayList<String>()
        var p = 0
        while (p + 2 <= raw.size) {
            val len = raw[p].toInt() and 0xFF
            val type = raw[p + 1].toInt() and 0xFF
            if (len < 2 || p + len > raw.size) {
                out += "(잘린 디스크립터 @${p})"
                break
            }
            out += "%-14s len=%-2d [%s]".format(descName(type), len, Hex.of(raw, p, len, 24))
            p += len
        }
        return out
    }

    private fun descName(t: Int) = when (t) {
        0x01 -> "DEVICE"
        0x02 -> "CONFIGURATION"
        0x04 -> "INTERFACE"
        0x05 -> "ENDPOINT"
        0x0B -> "IAD"
        0x24 -> "CS_INTERFACE"
        0x25 -> "CS_ENDPOINT"
        else -> "type 0x%02X".format(t)
    }

    private fun className(c: Int) = when (c) {
        UsbConstants.USB_CLASS_COMM -> "CDC-Comm"
        UsbConstants.USB_CLASS_CDC_DATA -> "CDC-Data"
        UsbConstants.USB_CLASS_VENDOR_SPEC -> "Vendor"
        UsbConstants.USB_CLASS_HID -> "HID"
        UsbConstants.USB_CLASS_MASS_STORAGE -> "MassStorage"
        UsbConstants.USB_CLASS_AUDIO -> "Audio"
        UsbConstants.USB_CLASS_WIRELESS_CONTROLLER -> "Wireless(BT)"
        else -> "class"
    }

    private fun xferName(t: Int) = when (t) {
        UsbConstants.USB_ENDPOINT_XFER_BULK -> "BULK"
        UsbConstants.USB_ENDPOINT_XFER_INT -> "INT "
        UsbConstants.USB_ENDPOINT_XFER_ISOC -> "ISOC"
        else -> "CTRL"
    }
}
