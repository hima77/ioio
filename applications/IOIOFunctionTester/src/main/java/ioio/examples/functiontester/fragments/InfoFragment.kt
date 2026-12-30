package ioio.examples.functiontester.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import ioio.examples.functiontester.IOIOViewModel
import ioio.examples.functiontester.R

class InfoFragment : Fragment() {

    private val viewModel: IOIOViewModel by activityViewModels()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_info, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val tvStatus = view.findViewById<TextView>(R.id.tvConnectionStatus)
        val tvBoardInfo = view.findViewById<TextView>(R.id.tvBoardInfo)
        val tvLog = view.findViewById<TextView>(R.id.tvLog)

        viewModel.connected.observe(viewLifecycleOwner) { connected ->
            tvStatus.text = if (connected) "Connected" else "Waiting for IOIO\u2026"
        }

        viewModel.boardInfo.observe(viewLifecycleOwner) { info ->
            tvBoardInfo.text = info.ifEmpty { "N/A" }
        }

        viewModel.logMessages.observe(viewLifecycleOwner) { log ->
            tvLog.text = log
        }
    }
}
