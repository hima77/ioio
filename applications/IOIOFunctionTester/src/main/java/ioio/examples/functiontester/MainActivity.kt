package ioio.examples.functiontester

import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import androidx.viewpager2.widget.ViewPager2
import ioio.lib.api.IOIO
import ioio.lib.api.exception.ConnectionLostException
import ioio.lib.util.BaseIOIOLooper
import ioio.lib.util.IOIOLooper
import ioio.lib.util.android.IOIOActivity

class MainActivity : IOIOActivity() {

    private lateinit var viewModel: IOIOViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        viewModel = ViewModelProvider(this)[IOIOViewModel::class.java]

        val viewPager = findViewById<ViewPager2>(R.id.viewPager)
        val tabLayout = findViewById<TabLayout>(R.id.tabLayout)
        val adapter = TabPagerAdapter(this)
        viewPager.adapter = adapter
        viewPager.offscreenPageLimit = adapter.itemCount

        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            tab.text = adapter.tabTitles[position]
        }.attach()
    }

    override fun createIOIOLooper(): IOIOLooper {
        return object : BaseIOIOLooper() {
            @Throws(ConnectionLostException::class)
            override fun setup() {
                viewModel.setIOIO(ioio_)
                viewModel.setConnected(true)
                val info = buildString {
                    appendLine("IOIOLib: ${ioio_.getImplVersion(IOIO.VersionType.IOIOLIB_VER)}")
                    appendLine("Firmware: ${ioio_.getImplVersion(IOIO.VersionType.APP_FIRMWARE_VER)}")
                    appendLine("Bootloader: ${ioio_.getImplVersion(IOIO.VersionType.BOOTLOADER_VER)}")
                    appendLine("Hardware: ${ioio_.getImplVersion(IOIO.VersionType.HARDWARE_VER)}")
                }
                viewModel.setBoardInfo(info)
                viewModel.appendLog("IOIO connected")
            }

            @Throws(ConnectionLostException::class, InterruptedException::class)
            override fun loop() {
                Thread.sleep(100)
            }

            override fun disconnected() {
                viewModel.setIOIO(null)
                viewModel.setConnected(false)
                viewModel.appendLog("IOIO disconnected")
            }

            @Deprecated("Deprecated in Java")
            override fun incompatible() {
                viewModel.appendLog("Incompatible firmware!")
            }
        }
    }
}
