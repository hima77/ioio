package ioio.examples.functiontester.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import ioio.examples.functiontester.IOIOViewModel
import ioio.examples.functiontester.R
import ioio.lib.api.IOIO
import ioio.lib.api.Uart
import java.io.InputStream
import java.io.OutputStream

class UartFragment : Fragment() {

    private val viewModel: IOIOViewModel by activityViewModels()
    private var openedOn: IOIO? = null
    private var uart: Uart? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    @Volatile private var running = false
    private var readThread: Thread? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_uart, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val etRxPin = view.findViewById<EditText>(R.id.etRxPin)
        val etTxPin = view.findViewById<EditText>(R.id.etTxPin)
        val etBaud = view.findViewById<EditText>(R.id.etBaud)
        val spinParity = view.findViewById<Spinner>(R.id.spinParity)
        val spinStopBits = view.findViewById<Spinner>(R.id.spinStopBits)
        val btnStart = view.findViewById<Button>(R.id.btnStart)
        val btnStop = view.findViewById<Button>(R.id.btnStop)
        val etSendData = view.findViewById<EditText>(R.id.etSendData)
        val btnSend = view.findViewById<Button>(R.id.btnSend)
        val tvConsole = view.findViewById<TextView>(R.id.tvConsole)
        val scrollConsole = view.findViewById<ScrollView>(R.id.scrollConsole)

        spinParity.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item,
            Uart.Parity.values().map { it.name })
        spinStopBits.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item,
            Uart.StopBits.values().map { it.name })

        btnStart.setOnClickListener {
            val ioio = viewModel.ioio.value ?: run {
                appendConsole(tvConsole, scrollConsole, "[!] IOIO not connected")
                return@setOnClickListener
            }
            val rxPin = etRxPin.text.toString().toIntOrNull() ?: return@setOnClickListener
            val txPin = etTxPin.text.toString().toIntOrNull() ?: return@setOnClickListener
            val baud = etBaud.text.toString().toIntOrNull() ?: 9600
            val parity = Uart.Parity.values()[spinParity.selectedItemPosition]
            val stopBits = Uart.StopBits.values()[spinStopBits.selectedItemPosition]

            try {
                val u = ioio.openUart(rxPin, txPin, baud, parity, stopBits)
                uart = u
                inputStream = u.inputStream
                outputStream = u.outputStream
                appendConsole(tvConsole, scrollConsole, "[i] UART opened: RX=$rxPin TX=$txPin baud=$baud $parity $stopBits")

                running = true
                readThread = Thread {
                    val buf = ByteArray(256)
                    try {
                        while (running) {
                            val available = inputStream?.available() ?: 0
                            if (available > 0) {
                                val n = inputStream?.read(buf, 0, minOf(available, buf.size)) ?: 0
                                if (n > 0) {
                                    val hex = buf.take(n).joinToString(" ") { "%02X".format(it) }
                                    activity?.runOnUiThread { appendConsole(tvConsole, scrollConsole, "[RX] $hex") }
                                }
                            } else {
                                Thread.sleep(50)
                            }
                        }
                    } catch (_: InterruptedException) {
                        // Normal exit: Stop interrupts this thread.
                    } catch (e: Exception) {
                        if (running) activity?.runOnUiThread { appendConsole(tvConsole, scrollConsole, "[!] Read error: ${e.message}") }
                    }
                }.also { it.start() }

                openedOn = ioio
                btnStart.isEnabled = false
                btnStop.isEnabled = true
                btnSend.isEnabled = true
            } catch (e: Exception) {
                appendConsole(tvConsole, scrollConsole, "[!] Error: ${e.message}")
            }
        }

        btnSend.setOnClickListener {
            val data = etSendData.text.toString()
            if (data.isEmpty()) return@setOnClickListener
            try {
                val bytes = parseHexOrText(data)
                outputStream?.write(bytes)
                outputStream?.flush()
                val hex = bytes.joinToString(" ") { "%02X".format(it) }
                appendConsole(tvConsole, view.findViewById(R.id.scrollConsole), "[TX] $hex")
            } catch (e: Exception) {
                appendConsole(tvConsole, view.findViewById(R.id.scrollConsole), "[!] Send error: ${e.message}")
            }
        }

        fun closeAndReset(message: String) {
            stop()
            btnStart.isEnabled = true
            btnStop.isEnabled = false
            btnSend.isEnabled = false
            appendConsole(tvConsole, scrollConsole, message)
        }

        btnStop.setOnClickListener { closeAndReset("[i] UART closed") }

        // A reconnect always yields a new IOIO instance, so anything opened on another one is dead.
        viewModel.ioio.observe(viewLifecycleOwner) { current ->
            if (openedOn != null && current !== openedOn) {
                closeAndReset("[!] IOIO disconnected, press Start to reopen")
            }
        }
    }

    private fun parseHexOrText(data: String): ByteArray {
        val hexPattern = Regex("^[0-9A-Fa-f\\s]+$")
        return if (hexPattern.matches(data) && data.length >= 2) {
            data.replace("\\s".toRegex(), "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        } else {
            data.toByteArray()
        }
    }

    private fun stop() {
        openedOn = null
        running = false
        readThread?.interrupt()
        readThread = null
        try { uart?.close() } catch (_: Exception) {}
        uart = null
        inputStream = null
        outputStream = null
    }

    private fun appendConsole(tv: TextView, sv: ScrollView, msg: String) {
        val current = tv.text.toString()
        tv.text = if (current.isEmpty()) msg else "$current\n$msg"
        sv.post { sv.fullScroll(View.FOCUS_DOWN) }
    }

    override fun onDestroyView() {
        stop()
        super.onDestroyView()
    }
}
