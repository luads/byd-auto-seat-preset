package dev.lua.seatpreset

import org.json.JSONObject
import java.util.Locale

enum class Projection(val title:String,internal val pkg:String) {
  NONE("Leave as is",""), ANDROID("Android Auto","com.ts.androidauto.app"), APPLE("CarPlay","com.ts.carplay.app")
}

enum class DisplayField(val label:String,val range:IntRange) {
  HEIGHT("HUD height",1..21), ANGLE("HUD angle",1..11), LIGHT("HUD brightness",1..11),
  NAV("Cluster navigation",1..4);

  fun format(raw:Int?):String {
    if(raw==null) return "Leave as is"
    require(raw in range)
    return when(this) {
      HEIGHT -> if(raw>11) "+${raw-11}" else (raw-11).toString()
      ANGLE -> String.format(Locale.ROOT,"%.1f°",(raw-6)*0.4)
      LIGHT -> "$raw / 11"
      NAV -> listOf("Off","Simple","Small","Full")[raw-1]
    }
  }
}

/** Levels are the exact native values. Missing fields never become a write. */
data class CabinProfile(
  val display:Map<DisplayField,Int> = emptyMap(),
  val projection:Projection = Projection.NONE,
  val pairedKey:String? = null,
  val afterSeat:Boolean = false
) {
  init {
    require(display.all { (field,value)->value in field.range })
    require(pairedKey==null || pairedKey.matches(Regex("[0-9a-f]{64}")))
    require(!afterSeat || configured())
  }
  fun configured()=display.isNotEmpty() || projection!=Projection.NONE || pairedKey!=null
  fun summary()=listOfNotNull(
    if(display.keys.any { it!=DisplayField.NAV }) "HUD" else null,
    if(DisplayField.NAV in display) "Cluster" else null,
    if(projection!=Projection.NONE) projection.title else if(pairedKey!=null) "Bluetooth" else null
  ).joinToString(" · ")

  fun encode()=JSONObject().apply {
    display.forEach { (k,v)-> put(k.name,v) }
    put("projection",projection.name)
    pairedKey?.let { put("pairedKey",it) }
    put("afterSeat",afterSeat)
  }
  companion object {
    fun decode(obj:JSONObject):CabinProfile {
      val fields=DisplayField.values().associateBy { it.name }
      require(obj.keys().asSequence().all { it in fields || it in setOf("projection","pairedKey","afterSeat") })
      val values=fields.values.filter { obj.has(it.name) }.associateWith { obj.get(it.name) as? Int ?: error("Invalid display level") }
      return CabinProfile(values,Projection.valueOf(obj.get("projection") as String),
        if(obj.has("pairedKey")) obj.get("pairedKey") as String else null,obj.get("afterSeat") as Boolean)
    }
  }
}

internal object CabinPolicy {
  fun follow(preset:Preset,success:Boolean,origin:RecallOrigin,active:Boolean)=
    origin==RecallOrigin.CARD && success && active && preset.position!=null && preset.cabin.afterSeat

  fun guard(start:Long,now:Long,sample:VehicleSnapshot,foreground:Boolean) {
    check(foreground && start>=0 && now>=start && now-start<=10_000) { "Driver setup expired" }
    RecallPolicy.blockReason(sample,now)?.let { error(it) }
  }

  // Independent results, never retries a setter. A lost guard stops the whole request.
  fun apply(display:Map<DisplayField,Int>,guard:()->Unit,read:(DisplayField)->Int?,
      write:(DisplayField,Int)->Unit,pause:()->Unit,audit:(String)->Unit):List<String> {
    val skipped=mutableListOf<String>()
    for((field,target) in display) {
      require(target in field.range)
      guard()
      val before=runCatching { read(field) }.getOrNull()
      audit("field=$field before=$before target=$target")
      if(before==null || before !in field.range) { skipped+=field.label;continue }
      if(before==target) continue
      guard()
      val ok=runCatching {
        write(field,target)
        pause()
        val actual=read(field)
        audit("field=$field after=$actual")
        actual==target
      }.getOrElse { audit("field=$field failed=${it.javaClass.simpleName}");false }
      if(!ok) skipped+=field.label
    }
    return skipped
  }
}
