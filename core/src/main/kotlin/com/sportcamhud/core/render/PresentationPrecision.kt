package com.sportcamhud.core.render

import com.sportcamhud.core.layout.IndicatorConfig

/** Windows precision contract: chart alias wins only for charts; integer-only fields remain integer. */
object PresentationPrecision {
    fun canonical(field:String):String = field.lowercase().removePrefix("fit_").removePrefix("dev_")
        .removeSuffix("_text").removeSuffix("_visual")
    private val integerFields=setOf("heart_rate","hr","cadence","cad","power","curvpower","iso","exposure")
    fun integerOnly(cfg:IndicatorConfig, field:String?):Boolean =
        listOfNotNull(field,cfg.string("field",""),cfg.key).any { canonical(it) in integerFields }
    fun resolve(cfg:IndicatorConfig, field:String?):Int {
        if(integerOnly(cfg,field)) return 0
        val f=canonical(field ?: cfg.string("field",cfg.key))
        val default=when {
            "garmin_battery" in f || f in setOf("battery","battery_pct","battery_soc") -> 2
            cfg.form in setOf("bar","segment_bar","gauge","chart") -> 1
            "voltage" in f -> 2
            f in setOf("speed","enhanced_speed","ground_speed","distance","dist","alt","altitude","temperature","atemp","garmin_temperature","device_temperature") -> 1
            else -> 0
        }
        val first=if(cfg.form=="chart") "decimal_places" else "decimals"
        val second=if(first=="decimals") "decimal_places" else "decimals"
        return cfg.int(first,cfg.int(second,default)).coerceIn(0,2)
    }
}
