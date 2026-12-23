package com.sportcamhud.core.telemetry

/** Immutable presentation-only estimate. Raw FIT samples remain unchanged.
 * Windows uses the median seconds-per-percent across descending milestones;
 * an isolated reading never creates a fictional discharge slope.
 */
class BatteryPresentation private constructor(private val anchor:Long, private val initial:Double, private val rate:Double) {
    fun valueAt(t:Long):Double? = if(t<anchor) null else (initial-rate*(t-anchor)/1000.0).coerceIn(0.0,100.0)
    companion object {
        fun isPercentField(field:String):Boolean =
            field.lowercase().removePrefix("fit_").removePrefix("dev_") in setOf(
                "battery","battery_soc","battery_pct","garmin_battery_percent","battery_level","gopro_battery","battery_percent")
        fun build(series:Series):BatteryPresentation? {
            var firstTime=0L; var firstValue=0.0; var lastTime=0L; var lastValue=0.0; var found=false
            val rates=ArrayList<Double>()
            for(i in 0 until series.size) {
                val t=series.times[i]; val v=series.values[i]
                if(!v.isFinite() || v !in 0.0..100.0) continue
                if(!found) { firstTime=t; firstValue=v; lastTime=t; lastValue=v; found=true }
                else if(v<lastValue && t>lastTime) {
                    rates.add((t-lastTime)/1000.0/(lastValue-v)); lastTime=t; lastValue=v
                }
            }
            if(!found) return null
            rates.sort()
            val median=if(rates.isEmpty()) 0.0 else if(rates.size%2==1) rates[rates.size/2]
                else (rates[rates.size/2-1]+rates[rates.size/2])/2
            return BatteryPresentation(firstTime,firstValue,if(median>0) 1.0/median else 0.0)
        }
    }
}
