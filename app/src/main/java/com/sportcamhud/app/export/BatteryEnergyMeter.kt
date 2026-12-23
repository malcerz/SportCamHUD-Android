package com.sportcamhud.app.export

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock

/** Net battery discharge of the ENTIRE device, not app/GPU power. */
data class EnergyStats(
    val powerW: Double? = null,
    val averageW: Double? = null,
    val energyWh: Double? = null,
    val chargeMah: Double? = null,
    val temperatureC: Double? = null,
    val plugged: Boolean = false,
)

internal class BatteryEnergyMeter(private val context: Context) {
    private val battery = context.getSystemService(BatteryManager::class.java)
    private var previousAt = 0L
    private var previousW: Double? = null
    private var previousMa: Double? = null
    private var wh = 0.0
    private var mah = 0.0
    private var measuredHours = 0.0
    private var interrupted = false

    fun sample(): EnergyStats {
        val now = SystemClock.elapsedRealtime()
        val state = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val plugged = state?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
        val mv = state?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val temp = state?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE }?.div(10.0)
        val ua = runCatching { battery?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }.getOrNull()
        val ma = ua?.takeIf { it != Long.MIN_VALUE && it != Int.MIN_VALUE.toLong() && it < 0L && plugged == 0 }
            ?.let { -it / 1000.0 }
        val w = ma?.takeIf { mv > 0 }?.let { it * mv / 1_000_000.0 }
        if (previousAt > 0L) {
            val hours = (now - previousAt) / 3_600_000.0
            val oldW = previousW
            val oldMa = previousMa
            if (oldW != null && oldMa != null && w != null && ma != null && hours in 0.0..0.005) {
                wh += (oldW + w) / 2 * hours
                mah += (oldMa + ma) / 2 * hours
                measuredHours += hours
            } else if (hours > 0.0) interrupted = true
        }
        previousAt = now
        previousW = w
        previousMa = ma
        val complete = measuredHours > 0.0 && !interrupted && plugged == 0
        return EnergyStats(w, if (complete) wh / measuredHours else null,
            wh.takeIf { complete }, mah.takeIf { complete }, temp, plugged > 0)
    }
}
