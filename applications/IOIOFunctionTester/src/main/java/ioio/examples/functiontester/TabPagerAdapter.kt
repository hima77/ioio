package ioio.examples.functiontester

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import ioio.examples.functiontester.fragments.*

class TabPagerAdapter(activity: FragmentActivity) : FragmentStateAdapter(activity) {

    val tabTitles = listOf("Info", "Digital", "Analog", "PWM", "UART", "SPI", "I2C", "CapSense")

    override fun getItemCount(): Int = tabTitles.size

    override fun createFragment(position: Int): Fragment = when (position) {
        0 -> InfoFragment()
        1 -> DigitalIOFragment()
        2 -> AnalogInputFragment()
        3 -> PwmFragment()
        4 -> UartFragment()
        5 -> SpiFragment()
        6 -> I2cFragment()
        7 -> CapSenseFragment()
        else -> InfoFragment()
    }
}
