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
import ioio.lib.api.SpiMaster

class SpiFragment : Fragment() {

    private companion object {
        /** The protocol encodes the total transaction length in 6 bits (1..64 bytes). */
        const val MAX_TRANSACTION_BYTES = 64
    }

    private val viewModel: IOIOViewModel by activityViewModels()
    private var openedOn: IOIO? = null
    private var spi: SpiMaster? = null
    private var transferThread: Thread? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_spi, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val etMiso = view.findViewById<EditText>(R.id.etMiso)
        val etMosi = view.findViewById<EditText>(R.id.etMosi)
        val etClk = view.findViewById<EditText>(R.id.etClk)
        val etSs = view.findViewById<EditText>(R.id.etSs)
        val spinRate = view.findViewById<Spinner>(R.id.spinRate)
        val btnStart = view.findViewById<Button>(R.id.btnStart)
        val btnStop = view.findViewById<Button>(R.id.btnStop)
        val etSendData = view.findViewById<EditText>(R.id.etSendData)
        val btnSend = view.findViewById<Button>(R.id.btnSend)
        val tvConsole = view.findViewById<TextView>(R.id.tvConsole)
        val scrollConsole = view.findViewById<ScrollView>(R.id.scrollConsole)

        val rates = SpiMaster.Rate.values()
        spinRate.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item,
            rates.map { it.name })
        // default to 1M
        val defaultIdx = rates.indexOfFirst { it == SpiMaster.Rate.RATE_1M }
        if (defaultIdx >= 0) spinRate.setSelection(defaultIdx)

        btnStart.setOnClickListener {
            val ioio = viewModel.ioio.value ?: run {
                appendConsole(tvConsole, scrollConsole, "[!] IOIO not connected")
                return@setOnClickListener
            }
            val miso = etMiso.text.toString().toIntOrNull() ?: return@setOnClickListener
            val mosi = etMosi.text.toString().toIntOrNull() ?: return@setOnClickListener
            val clk = etClk.text.toString().toIntOrNull() ?: return@setOnClickListener
            val ss = etSs.text.toString().toIntOrNull() ?: return@setOnClickListener
            val rate = rates[spinRate.selectedItemPosition]

            try {
                val s = ioio.openSpiMaster(miso, mosi, clk, ss, rate)
                spi = s
                appendConsole(tvConsole, scrollConsole, "[i] SPI opened: MISO=$miso MOSI=$mosi CLK=$clk SS=$ss rate=$rate")

                openedOn = ioio
                btnStart.isEnabled = false
                btnStop.isEnabled = true
                btnSend.isEnabled = true
            } catch (e: Exception) {
                appendConsole(tvConsole, scrollConsole, "[!] Error: ${e.message}")
            }
        }

        // Transfers block until the IOIO answers, so they must not run on the UI thread.
        fun transfer(errorPrefix: String, block: (SpiMaster) -> String) {
            val device = spi ?: return
            btnSend.isEnabled = false
            transferThread = Thread {
                val message = try {
                    block(device)
                } catch (e: Exception) {
                    "[!] $errorPrefix: ${e.message}"
                }
                activity?.runOnUiThread {
                    // Ignore results that arrive after Stop or a disconnect.
                    if (spi === device) {
                        appendConsole(tvConsole, scrollConsole, message)
                        btnSend.isEnabled = true
                    }
                }
            }.also { it.start() }
        }

        btnSend.setOnClickListener {
            val data = etSendData.text.toString().replace("\\s".toRegex(), "")
            if (data.isEmpty()) return@setOnClickListener
            val writeBytes = try {
                data.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            } catch (e: NumberFormatException) {
                appendConsole(tvConsole, scrollConsole, "[!] Error: ${e.message}")
                return@setOnClickListener
            }
            val totalSize = writeBytes.size * 2  // read same amount back
            if (totalSize > MAX_TRANSACTION_BYTES) {
                appendConsole(tvConsole, scrollConsole,
                    "[!] Too long: ${writeBytes.size} bytes (max ${MAX_TRANSACTION_BYTES / 2})")
                return@setOnClickListener
            }
            transfer("Error") { device ->
                val response = ByteArray(totalSize)
                device.writeRead(writeBytes, writeBytes.size, totalSize, response, totalSize)
                val txHex = writeBytes.joinToString(" ") { "%02X".format(it) }
                val rxHex = response.joinToString(" ") { "%02X".format(it) }
                "[TX] $txHex\n[RX] $rxHex"
            }
        }

        fun closeAndReset(message: String) {
            stop()
            btnStart.isEnabled = true
            btnStop.isEnabled = false
            btnSend.isEnabled = false
            appendConsole(tvConsole, scrollConsole, message)
        }

        btnStop.setOnClickListener { closeAndReset("[i] SPI closed") }

        // A reconnect always yields a new IOIO instance, so anything opened on another one is dead.
        viewModel.ioio.observe(viewLifecycleOwner) { current ->
            if (openedOn != null && current !== openedOn) {
                closeAndReset("[!] IOIO disconnected, press Start to reopen")
            }
        }
    }

    private fun stop() {
        openedOn = null
        transferThread?.interrupt()
        transferThread = null
        try { spi?.close() } catch (_: Exception) {}
        spi = null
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
