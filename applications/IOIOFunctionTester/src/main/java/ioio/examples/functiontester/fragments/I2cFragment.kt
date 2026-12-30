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
import ioio.lib.api.TwiMaster

class I2cFragment : Fragment() {

    private val viewModel: IOIOViewModel by activityViewModels()
    private var openedOn: IOIO? = null
    private var twi: TwiMaster? = null
    private var transferThread: Thread? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_i2c, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val etTwiNum = view.findViewById<EditText>(R.id.etTwiNum)
        val spinRate = view.findViewById<Spinner>(R.id.spinRate)
        val cbSmbus = view.findViewById<CheckBox>(R.id.cbSmbus)
        val etAddress = view.findViewById<EditText>(R.id.etAddress)
        val btnStart = view.findViewById<Button>(R.id.btnStart)
        val btnStop = view.findViewById<Button>(R.id.btnStop)
        val etWriteData = view.findViewById<EditText>(R.id.etWriteData)
        val btnWrite = view.findViewById<Button>(R.id.btnWrite)
        val etReadSize = view.findViewById<EditText>(R.id.etReadSize)
        val btnRead = view.findViewById<Button>(R.id.btnRead)
        val tvConsole = view.findViewById<TextView>(R.id.tvConsole)
        val scrollConsole = view.findViewById<ScrollView>(R.id.scrollConsole)

        val rates = TwiMaster.Rate.values()
        spinRate.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item,
            rates.map { it.name })

        btnStart.setOnClickListener {
            val ioio = viewModel.ioio.value ?: run {
                appendConsole(tvConsole, scrollConsole, "[!] IOIO not connected")
                return@setOnClickListener
            }
            val twiNum = etTwiNum.text.toString().toIntOrNull() ?: 0
            val rate = rates[spinRate.selectedItemPosition]
            val smbus = cbSmbus.isChecked

            try {
                val t = ioio.openTwiMaster(twiNum, rate, smbus)
                twi = t
                appendConsole(tvConsole, scrollConsole, "[i] I2C opened: TWI$twiNum rate=$rate smbus=$smbus")

                openedOn = ioio
                btnStart.isEnabled = false
                btnStop.isEnabled = true
                btnWrite.isEnabled = true
                btnRead.isEnabled = true
            } catch (e: Exception) {
                appendConsole(tvConsole, scrollConsole, "[!] Error: ${e.message}")
            }
        }

        // Transfers block until the IOIO answers, so they must not run on the UI thread.
        fun transfer(errorPrefix: String, block: (TwiMaster) -> String) {
            val device = twi ?: return
            btnWrite.isEnabled = false
            btnRead.isEnabled = false
            transferThread = Thread {
                val message = try {
                    block(device)
                } catch (e: Exception) {
                    "[!] $errorPrefix: ${e.message}"
                }
                activity?.runOnUiThread {
                    // Ignore results that arrive after Stop or a disconnect.
                    if (twi === device) {
                        appendConsole(tvConsole, scrollConsole, message)
                        btnWrite.isEnabled = true
                        btnRead.isEnabled = true
                    }
                }
            }.also { it.start() }
        }

        btnWrite.setOnClickListener {
            val addr = etAddress.text.toString().toIntOrNull(16) ?: return@setOnClickListener
            val data = etWriteData.text.toString().replace("\\s".toRegex(), "")
            if (data.isEmpty()) return@setOnClickListener
            transfer("Write error") { device ->
                val writeBytes = data.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                val result = device.writeRead(addr, false, writeBytes, writeBytes.size, ByteArray(0), 0)
                val hex = writeBytes.joinToString(" ") { "%02X".format(it) }
                "[W] addr=0x${"%02X".format(addr)} data=$hex ack=$result"
            }
        }

        btnRead.setOnClickListener {
            val addr = etAddress.text.toString().toIntOrNull(16) ?: return@setOnClickListener
            val readSize = etReadSize.text.toString().toIntOrNull() ?: 1
            transfer("Read error") { device ->
                val response = ByteArray(readSize)
                val result = device.writeRead(addr, false, ByteArray(0), 0, response, readSize)
                val hex = response.joinToString(" ") { "%02X".format(it) }
                "[R] addr=0x${"%02X".format(addr)} data=$hex ack=$result"
            }
        }

        fun closeAndReset(message: String) {
            stop()
            btnStart.isEnabled = true
            btnStop.isEnabled = false
            btnWrite.isEnabled = false
            btnRead.isEnabled = false
            appendConsole(tvConsole, scrollConsole, message)
        }

        btnStop.setOnClickListener { closeAndReset("[i] I2C closed") }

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
        try { twi?.close() } catch (_: Exception) {}
        twi = null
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
