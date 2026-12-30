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
import ioio.lib.api.AnalogInput
import ioio.lib.api.IOIO

class AnalogInputFragment : Fragment() {

    private val viewModel: IOIOViewModel by activityViewModels()
    private var openedOn: IOIO? = null
    private var analogInput: AnalogInput? = null
    @Volatile private var running = false
    private var thread: Thread? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_analog, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val etPin = view.findViewById<EditText>(R.id.etPin)
        val btnStart = view.findViewById<Button>(R.id.btnStart)
        val btnStop = view.findViewById<Button>(R.id.btnStop)
        val tvVoltage = view.findViewById<TextView>(R.id.tvVoltage)
        val tvRatio = view.findViewById<TextView>(R.id.tvRatio)
        val progressBar = view.findViewById<ProgressBar>(R.id.progressBar)
        val tvLog = view.findViewById<TextView>(R.id.tvLog)

        btnStart.setOnClickListener {
            val ioio = viewModel.ioio.value ?: run {
                appendLog(tvLog, "IOIO not connected")
                return@setOnClickListener
            }
            val pinNum = etPin.text.toString().toIntOrNull() ?: return@setOnClickListener

            try {
                val ain = ioio.openAnalogInput(pinNum)
                analogInput = ain
                appendLog(tvLog, "Opened analog pin $pinNum")

                running = true
                thread = Thread {
                    try {
                        while (running) {
                            val voltage = ain.getVoltage()
                            val ratio = ain.read()
                            activity?.runOnUiThread {
                                tvVoltage.text = String.format("Voltage: %.3f V", voltage)
                                tvRatio.text = String.format("Ratio: %.4f", ratio)
                                progressBar.progress = (ratio * 1000).toInt()
                            }
                            Thread.sleep(100)
                        }
                    } catch (_: InterruptedException) {
                        // Normal exit: Stop interrupts this thread.
                    } catch (e: Exception) {
                        if (running) activity?.runOnUiThread { appendLog(tvLog, "Read error: ${e.message}") }
                    }
                }.also { it.start() }

                openedOn = ioio
                btnStart.isEnabled = false
                btnStop.isEnabled = true
                etPin.isEnabled = false
            } catch (e: Exception) {
                appendLog(tvLog, "Error: ${e.message}")
            }
        }

        fun closeAndReset(message: String) {
            stop()
            btnStart.isEnabled = true
            btnStop.isEnabled = false
            etPin.isEnabled = true
            tvVoltage.text = "Voltage: -- V"
            tvRatio.text = "Ratio: --"
            progressBar.progress = 0
            appendLog(tvLog, message)
        }

        btnStop.setOnClickListener { closeAndReset("Analog input closed") }

        // A reconnect always yields a new IOIO instance, so anything opened on another one is dead.
        viewModel.ioio.observe(viewLifecycleOwner) { current ->
            if (openedOn != null && current !== openedOn) {
                closeAndReset("IOIO disconnected, press Start to reopen")
            }
        }
    }

    private fun stop() {
        openedOn = null
        running = false
        thread?.interrupt()
        thread = null
        try { analogInput?.close() } catch (_: Exception) {}
        analogInput = null
    }

    private fun appendLog(tv: TextView, msg: String) {
        val current = tv.text.toString()
        tv.text = if (current.isEmpty()) msg else "$current\n$msg"
    }

    override fun onDestroyView() {
        stop()
        super.onDestroyView()
    }
}
