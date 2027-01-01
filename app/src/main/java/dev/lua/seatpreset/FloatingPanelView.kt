package dev.lua.seatpreset

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Same layout for the window and inert settings preview. No vehicle call from the preview. */
object FloatingPanelView {
  fun create(context:Context,close:()->Unit,recall:(String)->Unit,previewOnly:Boolean=true,
             compact:Boolean=false,resize:()->Unit={}):View {
    fun dp(n:Int)=(n*context.resources.displayMetrics.density).toInt()
    fun shape(color:Int,radius:Int,border:Int=0xFF39434F.toInt())=GradientDrawable().apply {
      setColor(color);cornerRadius=dp(radius).toFloat();setStroke(dp(1).coerceAtLeast(1),border)
    }
    fun label(value:String,size:Float,color:Int)=TextView(context).apply {
      text=value;textSize=size;setTextColor(context.getColor(color))
      typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
      includeFontPadding=false;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;gravity=Gravity.CENTER
    }
    val root=LinearLayout(context).apply {
      orientation=LinearLayout.VERTICAL;setPadding(dp(10),dp(2),dp(10),dp(10))
      background=shape(context.getColor(R.color.matte_surface),22)
    }
    val header=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
    header.addView(label("⋮⋮   Seat Presets",15f,R.color.matte_muted).apply {
      gravity=Gravity.CENTER_VERTICAL;tag="panel-drag-handle";contentDescription="Drag panel"
      setPadding(dp(8),0,0,0)
    },LinearLayout.LayoutParams(0,dp(48),1f))
    header.addView(label(if(compact) "Full" else "Compact",15f,R.color.matte_blue).apply {
      tag="resize";contentDescription=if(compact) "Use full panel" else "Use compact panel"
      background=RippleDrawable(ColorStateList.valueOf(0x335AA8ED),null,shape(0xff000000.toInt(),12))
      setOnClickListener { resize() }
    },LinearLayout.LayoutParams(dp(84),dp(48)))
    header.addView(label("×",25f,R.color.matte_muted).apply {
      tag="close";contentDescription=if(previewOnly) "Close preview" else "Hide until next park"
      background=RippleDrawable(ColorStateList.valueOf(0x335AA8ED),null,shape(0xff000000.toInt(),12))
      setOnClickListener { close() }
    },LinearLayout.LayoutParams(dp(48),dp(48)))
    root.addView(header)
    val targets=LinearLayout(context).apply { tag="targets" }
    PresetStore(context).favourites().forEachIndexed { slot,preset ->
      val allowed=previewOnly || (preset.position!=null && Vehicle.adapter(context).recallValidated)
      val reason=when {
        allowed -> null
        preset.position==null -> "Not saved"
        else -> "Movement off"
      }
      val accent=if(slot==0) R.color.matte_blue else R.color.matte_ready
      val tint=if(slot==0) 0xff25374a.toInt() else 0xff263b39.toInt()
      val border=if(slot==0) 0xff395574.toInt() else 0xff3b5c56.toInt()
      val tile=LinearLayout(context).apply {
        orientation=LinearLayout.VERTICAL
        gravity=Gravity.CENTER
        setPadding(dp(6),dp(5),dp(6),dp(6))
        val face=if(allowed) shape(tint,16,border) else shape(context.getColor(R.color.matte_raised),16)
        background=RippleDrawable(ColorStateList.valueOf(0x335AA8ED),face,null)
        contentDescription=when {
          previewOnly -> "Preview ${preset.name}"
          reason!=null -> "${preset.name}, $reason"
          else -> "Load seat for ${preset.name}"
        }
        setOnClickListener { if(previewOnly || !Vehicle.moving()) recall(preset.id) }
        isEnabled=allowed
      }
      if(!compact) tile.addView(ImageView(context).apply {
        setImageResource(R.drawable.seat_matte);scaleType=ImageView.ScaleType.FIT_CENTER
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        alpha=if(allowed) 1f else .5f
      },LinearLayout.LayoutParams(-1,0,1f))
      val line=LinearLayout(context).apply { gravity=Gravity.CENTER }
      line.addView(label("0${slot+1}",14f,if(allowed) accent else R.color.matte_muted),LinearLayout.LayoutParams(dp(28),-2))
      line.addView(label(preset.name,if(compact) 17f else 19f,if(allowed) R.color.matte_silver else R.color.matte_muted),LinearLayout.LayoutParams(-2,-2))
      tile.addView(line,LinearLayout.LayoutParams(-1,-2))
      if(reason!=null) tile.addView(label(reason,13f,R.color.matte_caution))
      targets.addView(tile,LinearLayout.LayoutParams(0,-1,1f).apply { if(slot==0) marginEnd=dp(4) else marginStart=dp(4) })
    }
    root.addView(targets,LinearLayout.LayoutParams(-1,0,1f))
    if(!previewOnly) {
      root.addView(label("Stop",22f,R.color.matte_ink).apply {
        tag="stop-seat-load";background=shape(0xffffb4a9.toInt(),16)
        setOnClickListener { Vehicle.cancel();text="Stopping…" }
      },LinearLayout.LayoutParams(-1,0,1f))
      update(root)
    }
    return root
  }
  fun update(view:View) {
    val busy=Vehicle.loading()
    for(tag in listOf("resize","close","targets")) view.findViewWithTag<View>(tag).visibility=if(busy) View.GONE else View.VISIBLE
    view.findViewWithTag<TextView>("panel-drag-handle").apply {
      text=if(busy) SeatMotionState.progress else "⋮⋮   Seat Presets"
      contentDescription=if(busy) SeatMotionState.progress else "Drag panel"
    }
    view.findViewWithTag<TextView>("stop-seat-load").apply { visibility=if(busy) View.VISIBLE else View.GONE;if(!busy) text="Stop" }
  }
}
