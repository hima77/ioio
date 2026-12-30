package ioio.examples.functiontester

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import ioio.lib.api.IOIO

class IOIOViewModel : ViewModel() {

    private val _ioio = MutableLiveData<IOIO?>(null)
    val ioio: LiveData<IOIO?> = _ioio

    private val _connected = MutableLiveData(false)
    val connected: LiveData<Boolean> = _connected

    private val _boardInfo = MutableLiveData("")
    val boardInfo: LiveData<String> = _boardInfo

    private val _logMessages = MutableLiveData("")
    val logMessages: LiveData<String> = _logMessages

    fun setIOIO(ioio: IOIO?) {
        _ioio.postValue(ioio)
    }

    fun setConnected(connected: Boolean) {
        _connected.postValue(connected)
    }

    fun setBoardInfo(info: String) {
        _boardInfo.postValue(info)
    }

    fun appendLog(message: String) {
        val current = _logMessages.value ?: ""
        val updated = if (current.isEmpty()) message else "$current\n$message"
        _logMessages.postValue(updated)
    }
}
