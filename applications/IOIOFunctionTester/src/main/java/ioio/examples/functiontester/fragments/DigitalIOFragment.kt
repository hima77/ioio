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
import ioio.lib.api.Closeable
import ioio.lib.api.DigitalInput
import ioio.lib.api.DigitalOutput
import ioio.lib.api.IOIO

class DigitalIOFragment : Fragment() {

    private val viewModel: IOIOViewModel by activityViewModels()
    private var openedOn: IOIO? = null
    private var pin: Closeable? = null
    @Volatile private var running = false
    private var thread: Thread? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_digital_io, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val etPin = view.findViewById<EditText>(R.id.etPin)
        val rgMode = view.findViewById<RadioGroup>(R.id.rgMode)
        val btnStart = view.findViewById<Button>(R.id.btnStart)
        val btnStop = view.findViewById<Button>(R.id.btnStop)
        val layoutOutput = view.findViewById<LinearLayout>(R.id.layoutOutputControl)
        val btnHigh = view.findViewById<Button>(R.id.btnHigh)
        val btnLow = view.findViewById<Button>(R.id.btnLow)
        val tvValue = view.findViewById<TextView>(R.id.tvValue)
        val tvLog = view.findViewById<TextView>(R.id.tvLog)

        rgMode.setOnCheckedChangeListener { _, checkedId ->
            layoutOutput.visibility = if (checkedId == R.id.rbOutput) View.VISIBLE else View.GONE
        }

        btnStart.setOnClickListener {
            val ioio = viewModel.ioio.value ?: run {
                appendLog(tvLog, "IOIO not connected")
                return@setOnClickListener
            }
            val pinNum = etPin.text.toString().toIntOrNull() ?: return@setOnClickListener

            try {
                val isOutput = rgMode.checkedRadioButtonId == R.id.rbOutput
                if (isOutput) {
                    val dout: DigitalOutput = ioio.openDigitalOutput(pinNum, false)
                    pin = dout
                    appendLog(tvLog, "Opened pin $pinNum as Output")
                    tvValue.text = "Value: LOW"

                    btnHigh.setOnClickListener {
                        try { dout.write(true); tvValue.text = "Value: HIGH"; appendLog(tvLog, "Set HIGH") }
                        catch (e: Exception) { appendLog(tvLog, "Error: ${e.message}") }
                    }
                    btnLow.setOnClickListener {
                        try { dout.write(false); tvValue.text = "Value: LOW"; appendLog(tvLog, "Set LOW") }
                        catch (e: Exception) { appendLog(tvLog, "Error: ${e.message}") }
                    }
                } else {
                    val mode = when (rgMode.checkedRadioButtonId) {
                        R.id.rbInputFloat -> DigitalInput.Spec.Mode.FLOATING
                        R.id.rbInputPullDown -> DigitalInput.Spec.Mode.PULL_DOWN
                        else -> DigitalInput.Spec.Mode.PULL_UP
                    }
                    val din: DigitalInput = ioio.openDigitalInput(pinNum, mode)
                    pin = din
                    appendLog(tvLog, "Opened pin $pinNum as Input ($mode)")

                    running = true
                    thread = Thread {
                        try {
                            while (running) {
                                val value = din.read()
                                activity?.runOnUiThread { tvValue.text = "Value: ${if (value) "HIGH" else "LOW"}" }
                                Thread.sleep(100)
                            }
                        } catch (_: InterruptedException) {
                            // Normal exit: Stop interrupts this thread.
                        } catch (e: Exception) {
                            if (running) activity?.runOnUiThread { appendLog(tvLog, "Read error: ${e.message}") }
                        }
                    }.also { it.start() }
                }

                openedOn = ioio
                btnStart.isEnabled = false
                btnStop.isEnabled = true
                etPin.isEnabled = false
            } catch (e: Exception) {
                appendLog(tvLog, "Error: ${e.message}")
            }
        }

        fun closeAndReset(message: String) {
            stopPin()
            btnStart.isEnabled = true
            btnStop.isEnabled = false
            etPin.isEnabled = true
            tvValue.text = "Value: --"
            appendLog(tvLog, message)
        }

        btnStop.setOnClickListener { closeAndReset("Pin closed") }

        // A reconnect always yields a new IOIO instance, so anything opened on another one is dead.
        viewModel.ioio.observe(viewLifecycleOwner) { current ->
            if (openedOn != null && current !== openedOn) {
                closeAndReset("IOIO disconnected, press Start to reopen")
            }
        }
    }

    private fun stopPin() {
        openedOn = null
        running = false
        thread?.interrupt()
        thread = null
        try { pin?.close() } catch (_: Exception) {}
        pin = null
    }

    private fun appendLog(tv: TextView, msg: String) {
        val current = tv.text.toString()
        tv.text = if (current.isEmpty()) msg else "$current\n$msg"
    }

    override fun onDestroyView() {
        stopPin()
        super.onDestroyView()
    }
}
