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
import ioio.lib.api.PwmOutput

class PwmFragment : Fragment() {

    private val viewModel: IOIOViewModel by activityViewModels()
    private var openedOn: IOIO? = null
    private var pwmOutput: PwmOutput? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_pwm, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val etPin = view.findViewById<EditText>(R.id.etPin)
        val etFreq = view.findViewById<EditText>(R.id.etFreq)
        val btnStart = view.findViewById<Button>(R.id.btnStart)
        val btnStop = view.findViewById<Button>(R.id.btnStop)
        val tvDuty = view.findViewById<TextView>(R.id.tvDuty)
        val seekDuty = view.findViewById<SeekBar>(R.id.seekDuty)
        val tvLog = view.findViewById<TextView>(R.id.tvLog)

        seekDuty.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val duty = progress / 1000f
                tvDuty.text = String.format("Duty Cycle: %.1f%%", duty * 100)
                try { pwmOutput?.setDutyCycle(duty) } catch (e: Exception) {
                    appendLog(tvLog, "Error: ${e.message}")
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        btnStart.setOnClickListener {
            val ioio = viewModel.ioio.value ?: run {
                appendLog(tvLog, "IOIO not connected")
                return@setOnClickListener
            }
            val pinNum = etPin.text.toString().toIntOrNull() ?: return@setOnClickListener
            val freq = etFreq.text.toString().toIntOrNull() ?: 1000

            try {
                val pwm = ioio.openPwmOutput(pinNum, freq)
                pwmOutput = pwm
                pwm.setDutyCycle(seekDuty.progress / 1000f)
                appendLog(tvLog, "PWM opened on pin $pinNum @ ${freq}Hz")

                openedOn = ioio
                btnStart.isEnabled = false
                btnStop.isEnabled = true
                etPin.isEnabled = false
                etFreq.isEnabled = false
            } catch (e: Exception) {
                appendLog(tvLog, "Error: ${e.message}")
            }
        }

        fun closeAndReset(message: String) {
            stop()
            btnStart.isEnabled = true
            btnStop.isEnabled = false
            etPin.isEnabled = true
            etFreq.isEnabled = true
            appendLog(tvLog, message)
        }

        btnStop.setOnClickListener { closeAndReset("PWM closed") }

        // A reconnect always yields a new IOIO instance, so anything opened on another one is dead.
        viewModel.ioio.observe(viewLifecycleOwner) { current ->
            if (openedOn != null && current !== openedOn) {
                closeAndReset("IOIO disconnected, press Start to reopen")
            }
        }
    }

    private fun stop() {
        openedOn = null
        try { pwmOutput?.close() } catch (_: Exception) {}
        pwmOutput = null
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
