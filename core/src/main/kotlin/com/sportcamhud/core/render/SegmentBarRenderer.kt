package com.sportcamhud.core.render

import com.sportcamhud.core.layout.IndicatorConfig
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.*

/** Shared Windows Segment Bar presentation, independent of telemetry field and backend. */
object SegmentBarRenderer {
    fun isSegment(cfg: IndicatorConfig): Boolean = cfg.form == "segment_bar" ||
        (cfg.form == "bar" && cfg.string("bar_style", cfg.string("style", "")).trim().lowercase() in
            setOf("segment", "segments", "segmented", "segment_bar"))

    fun count(cfg: IndicatorConfig): Int = cfg.int("segment_count", cfg.int("segments", 20)).coerceIn(2, 200)

    fun fillAt(fraction: Double, count: Int, partial: Boolean): Pair<Int, Float> {
        val scaled = fraction.coerceIn(0.0, 1.0) * count
        return if (partial) floor(scaled).toInt() to (scaled - floor(scaled)).toFloat()
        else ceil(scaled - 1e-12).toInt().coerceIn(0, count) to 0f
    }

    private fun color(cfg: IndicatorConfig, key: String, fallback: Int): Int =
        Colors.parse(cfg.string(key, "")) ?: fallback

    private fun stops(cfg: IndicatorConfig): List<Int> {
        if ("segment_color_start" in cfg || "segment_color_end" in cfg)
            return listOf(color(cfg, "segment_color_start", 0xFF16A7AF.toInt()),
                color(cfg, "segment_color_end", 0xFFFF9A2E.toInt()))
        val legacy = (cfg.props["gradient"] as? JsonArray)?.mapNotNull {
            Colors.parse((it as? JsonPrimitive)?.content)
        }
        return legacy?.takeIf { it.size >= 2 } ?: listOf(0xFF16A7AF.toInt(), 0xFFFF9A2E.toInt())
    }

    private fun hls(c: Int): FloatArray {
        val r = Colors.red(c) / 255f; val g = Colors.green(c) / 255f; val b = Colors.blue(c) / 255f
        val hi = maxOf(r,g,b); val lo = minOf(r,g,b); val d = hi-lo; val l = (hi+lo)/2f
        if (d == 0f) return floatArrayOf(0f,l,0f)
        val s = d / (1f - abs(2f*l-1f))
        val h = when (hi) { r -> (g-b)/d; g -> (b-r)/d+2f; else -> (r-g)/d+4f }
        return floatArrayOf(((h/6f)%1f+1f)%1f,l,s)
    }

    private fun blend(a: Int, b: Int, t: Float, hlsMode: Boolean): Int {
        if (!hlsMode) return Colors.lerp(a,b,t)
        val x=hls(a); val y=hls(b)
        var dh=y[0]-x[0]; if (dh>0.5f) dh-=1f else if (dh< -0.5f) dh+=1f
        val h=((x[0]+dh*t)%1f+1f)%1f; val l=x[1]+(y[1]-x[1])*t; val s=x[2]+(y[2]-x[2])*t
        val c=(1f-abs(2f*l-1f))*s; val z=c*(1f-abs((h*6f)%2f-1f)); val m=l-c/2f
        val rgb=when ((h*6f).toInt()) {
            0 -> floatArrayOf(c,z,0f); 1 -> floatArrayOf(z,c,0f); 2 -> floatArrayOf(0f,c,z)
            3 -> floatArrayOf(0f,z,c); 4 -> floatArrayOf(z,0f,c); else -> floatArrayOf(c,0f,z)
        }
        return Colors.argb(255, ((rgb[0]+m)*255).roundToInt(), ((rgb[1]+m)*255).roundToInt(), ((rgb[2]+m)*255).roundToInt())
    }

    private fun segmentColor(cfg: IndicatorConfig, stops: List<Int>, thresholds: List<Pair<Double,Int>>, position: Float, value: Double): Int {
        val solid=color(cfg,"segment_color",0xFF16A7AF.toInt())
        return when(cfg.string("segment_color_mode","gradient").lowercase()) {
            "solid" -> solid
            "threshold" -> (thresholds.firstOrNull { value<=it.first } ?: thresholds.lastOrNull())?.second ?: solid
            else -> {
                val p=position.coerceIn(0f,1f)*(stops.size-1)
                val i=p.toInt().coerceAtMost(stops.size-2)
                blend(stops[i],stops[i+1],p-i,cfg.string("gradient_space","rgb").equals("hsv",true))
            }
        }
    }

    private fun align(s: String, fallback: HAlign): HAlign = when(s.lowercase()) {
        "left" -> HAlign.LEFT; "center" -> HAlign.CENTER; "right" -> HAlign.RIGHT; else -> fallback
    }

    fun draw(ctx: RenderContext, cfg: IndicatorConfig, value: Double?, formatted: String?, unit: String,
             label: String, range: Pair<Double,Double>, cx: Float, cy: Float) {
        val c=ctx.canvas
        val (lo,hi)=range
        val n=count(cfg)
        val width=max(80f,ctx.s(cfg.double("size",12.0),ctx.width))
        val baseFs=ctx.fontSize(cfg)
        val vfs=max(10f,baseFs*cfg.float("value_font_size",cfg.float("value_font_scale",1.70f)))
        val lfs=max(7f,baseFs*cfg.float("label_font_size",cfg.float("label_font_scale",0.72f)))
        val rfs=max(7f,baseFs*cfg.float("range_font_size",cfg.float("range_font_scale",0.82f)))
        val font=ctx.layout.fontFor(cfg)
        fun select(kind:String) = c.selectFont(cfg.string("${kind}_font","").ifBlank { font })
        val stroke=max(1f,ctx.outline)
        val textColor=color(cfg,"text_color",Colors.WHITE)
        val vStyle=TextStyle(vfs,color(cfg,"value_color",textColor),stroke)
        val lStyle=TextStyle(lfs,color(cfg,"label_color",textColor),stroke)
        val rStyle=TextStyle(rfs,color(cfg,"range_color",0xFFE0E0E0.toInt()),stroke)
        val showValue=cfg.bool("show_value",true)
        val showLabel=cfg.bool("show_label",true) && label.isNotBlank()
        val showMin=cfg.bool("show_min",true) && cfg.bool("show_range_labels",true)
        val showMax=cfg.bool("show_max",true) && cfg.bool("show_range_labels",true)
        val labelPos=cfg.string("label_position","bottom").lowercase()
        val title=if(cfg.bool("uppercase_label",true)) label.uppercase() else label
        val reverse=cfg.string("fill_direction",cfg.string("direction","forward")).equals("reverse",true)
        val partial=cfg.string("segment_fill_mode","whole").equals("partial",true)
        val frac=value?.takeIf { it.isFinite() }?.let { if(hi>lo) ((it-lo)/(hi-lo)).coerceIn(0.0,1.0) else 0.0 } ?: 0.0
        val (active,part)=fillAt(frac,n,partial)
        val barHeight=cfg.float("segment_height",0f).let { if(it>0f) max(8f,it) else max(16f,width*cfg.float("segment_height_ratio",0.105f)) }
        var gap=cfg.float("segment_gap",3f).coerceIn(0f,(width-n).coerceAtLeast(0f)/(n-1))
        val requestedW=cfg.float("segment_width",0f)
        val segW=if(requestedW>0f) {
            val w=requestedW.coerceAtMost(width/n)
            gap=min(gap,((width-w*n)/(n-1)).coerceAtLeast(0f)); w
        } else (width-gap*(n-1))/n
        val span=segW*n+gap*(n-1)
        val grow=cfg.bool("grow_height",true)
        val start=cfg.float("grow_start",0.55f).coerceIn(0f,1f)
        val radius=when(cfg.string("segment_shape","rounded").lowercase()) {
            "rectangle" -> 0f; "pill" -> segW/2f
            else -> cfg.float("segment_corner_radius",cfg.float("segment_radius",1f)).coerceAtLeast(0f)
        }
        val alpha=if("segment_inactive_opacity" in cfg) (cfg.double("segment_inactive_opacity",95.0/255)*255).roundToInt()
            else cfg.int("inactive_alpha",if("inactive_opacity" in cfg) (cfg.double("inactive_opacity",0.25)*255).roundToInt() else 95)
        val inactive=Colors.withAlpha(color(cfg,"segment_inactive_color",color(cfg,"inactive_color",0xFF3E3E3E.toInt())),alpha)
        val palette=stops(cfg)
        val thresholds=(cfg.props["segment_thresholds"] as? JsonArray)?.mapNotNull { item ->
            val obj=item as? JsonObject ?: return@mapNotNull null
            val v=(obj["value"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: return@mapNotNull null
            val col=Colors.parse((obj["color"] as? JsonPrimitive)?.content) ?: return@mapNotNull null
            v to col
        }?.sortedBy { it.first } ?: emptyList()
        val marker=cfg.string("marker_style","none").lowercase()
        val markerEnabled=marker!="none" && cfg.bool("show_marker",true)
        val markerPos=cfg.string("marker_position","top").lowercase()
        val markerSize=cfg.float("marker_size",8f).coerceAtLeast(1f)
        val markerOffset=cfg.float("marker_offset",0f).coerceAtLeast(0f)
        val markerTop=if(markerEnabled && markerPos=="top") markerSize+markerOffset else 0f
        val markerBottom=if(markerEnabled && markerPos=="bottom") markerSize+markerOffset else 0f
        select("value")
        val vh=if(showValue) c.capHeight(vfs)+stroke*2 else 0f
        select("label")
        val lh=if(showLabel) c.capHeight(lfs)+stroke*2 else 0f
        val lw=if(showLabel) c.textWidth(title,lfs)+stroke*2 else 0f
        select("range")
        val rh=if(showMin||showMax) c.capHeight(rfs)+stroke*2 else 0f
        val valueGap=if(showValue) cfg.float("value_gap",3f).coerceAtLeast(0f) else 0f
        val labelGap=cfg.float("label_gap",0f).coerceAtLeast(0f)
        val topExtra=if(showLabel&&labelPos=="top") lh+labelGap else 0f
        val bottomExtra=max(rh,if(showLabel&&labelPos=="bottom") lh else 0f)
        val rangeGap=cfg.float("range_gap",0f).coerceAtLeast(0f)
        val height=6f+topExtra+vh+valueGap+markerTop+barHeight+5f+markerBottom+bottomExtra+labelGap+rangeGap
        val leftSide=if(showLabel&&labelPos=="left") lw+6f else 0f
        val rightSide=if(showLabel&&labelPos=="right") lw+6f else 0f
        val left=cx-(span+leftSide+rightSide)/2f+leftSide
        val right=left+span
        val top=cy-height/2f+3f
        val barTop=top+topExtra+vh+valueGap+markerTop
        val bottom=barTop+barHeight
        for(i in 0 until n) {
            val index=if(reverse) n-1-i else i
            val p=i/(n-1f)
            val h=max(2f,barHeight*(if(grow) start+(1f-start)*index/(n-1f) else 1f))
            val x=left+i*(segW+gap)
            val r=min(radius,h/2f).coerceAtMost(segW/2f)
            c.fillRect(x+1,bottom-h+1,x+segW+1,bottom+1,Colors.argb(75,0,0,0),r)
            c.fillRect(x,bottom-h,x+segW,bottom,inactive,r)
            val amount=when { index<active -> 1f; index==active -> part; else -> 0f }
            if(amount>0f) {
                val col=segmentColor(cfg,palette,thresholds,p,lo+(hi-lo)*p)
                if(amount<1f) {
                    c.save()
                    if(reverse) c.clipRect(x+segW*(1f-amount),bottom-h,x+segW,bottom)
                    else c.clipRect(x,bottom-h,x+segW*amount,bottom)
                    c.fillRect(x,bottom-h,x+segW,bottom,col,r)
                    c.restore()
                } else c.fillRect(x,bottom-h,x+segW,bottom,col,r)
            }
        }
        if(markerEnabled && value!=null && value.isFinite()) {
            val x=left+span*frac.toFloat()
            val y=if(markerPos=="bottom") bottom+markerOffset+markerSize/2f else barTop-markerOffset-markerSize/2f
            val col=color(cfg,"marker_color",Colors.WHITE)
            when(marker) {
                "line" -> c.line(x,barTop-markerTop,x,bottom+markerBottom,col,max(1f,cfg.float("marker_width",2f)))
                "triangle" -> {
                    val sign=if(markerPos=="bottom") -1f else 1f
                    c.fillPolygon(floatArrayOf(x-markerSize/2,x+markerSize/2,x),floatArrayOf(y-sign*markerSize/2,y-sign*markerSize/2,y+sign*markerSize/2),3,col)
                }
                else -> c.fillCircle(x,y,markerSize/2,col)
            }
        }
        fun anchor(a:HAlign)=when(a){HAlign.LEFT->left; HAlign.RIGHT->right; HAlign.CENTER->(left+right)/2f}
        if(showValue) {
            select("value")
            var txt=formatted ?: "--"
            if(unit.isNotBlank() && txt.endsWith(unit)) txt=txt.removeSuffix(unit).trimEnd()
            val u=cfg.string("value_unit",unit)
            if(value!=null && cfg.bool("value_show_unit",cfg.bool("show_units",true)) && u.isNotBlank()) txt="$txt $u"
            val a=align(cfg.string("value_align","left"),HAlign.LEFT)
            c.text(txt,anchor(a),top+topExtra,vStyle,a,VAlign.TOP)
        }
        val bottomY=bottom+5f+markerBottom+labelGap
        if(showMin||showMax) {
            select("range")
            val d=cfg.int("range_decimals",if(unit=="%") 0 else cfg.int("decimals",1)).coerceIn(0,2)
            fun rt(v:Double)=BarRenderer.fmt(v,d)+(if(cfg.bool("range_units",false)&&unit.isNotBlank()) " $unit" else "")
            if(showMin) c.text(rt(lo),left,bottomY+rangeGap,rStyle,HAlign.LEFT,VAlign.TOP)
            if(showMax) c.text(rt(hi),right,bottomY+rangeGap,rStyle,HAlign.RIGHT,VAlign.TOP)
        }
        if(showLabel) {
            select("label")
            val a=align(cfg.string("label_align","center"),HAlign.CENTER)
            val ox=cfg.float("label_offset_x",0f)*ctx.scale1080
            val oy=cfg.float("label_offset_y",0f)*ctx.scale1080
            when(labelPos) {
                "left" -> c.text(title,left-6f+ox,(barTop+bottom)/2+oy,lStyle,HAlign.RIGHT,VAlign.MIDDLE)
                "right" -> c.text(title,right+6f+ox,(barTop+bottom)/2+oy,lStyle,HAlign.LEFT,VAlign.MIDDLE)
                "inside" -> c.text(title,(left+right)/2+ox,(barTop+bottom)/2+oy,lStyle,HAlign.CENTER,VAlign.MIDDLE)
                "top" -> c.text(title,(left+right)/2+ox,top+oy,lStyle,HAlign.CENTER,VAlign.TOP)
                else -> c.text(title,anchor(a)+ox,bottomY+oy,lStyle,a,VAlign.TOP)
            }
        }
        c.selectFont(font)
    }
}
