package dev.lua.seatpreset

import android.content.Context
import android.os.SystemClock

class UnsupportedVehicle : VehicleAdapter {
  override val source = "unverified"
  override val coordinateFormat = "unverified"
  override val recallValidated = false
  override fun snapshot() = VehicleSnapshot(null, null, null, null)
  override fun capture(): Position? = null
  override fun apply(position: Position): Boolean = false
}

@android.annotation.SuppressLint("ApplySharedPref")
class DemoVehicle(context: Context) : VehicleAdapter {
  private val prefs = StorageAccess.prefs(context, "demo-vehicle")
  override val source = "simulation"
  override val coordinateFormat = "simulation-v1"
  override val recallValidated = true
  override fun snapshot(): VehicleSnapshot {
    val now = SystemClock.elapsedRealtime()
    Startup.times.sampled(now)
    val freshness = prefs.getString("freshness", "Fresh")
    return VehicleSnapshot(
      if (freshness == "Unavailable") null else Gear.valueOf(prefs.getString("gear", "P")!!),
      if (freshness == "Unavailable") null else prefs.getBoolean("brake", true),
      null,
      when (freshness) { "Unavailable" -> null; "Stale" -> now - 10_000; else -> now },
    )
  }
  override fun accepts(position: Position) = DemoCoordinates.accepts(position)
  override fun capture(): Position {
    val value = prefs.getInt("position", 40).toDouble()
    Startup.times.sampled(SystemClock.elapsedRealtime())
    return Position(mapOf("demo-axis" to value), source, coordinateFormat)
  }
  override fun apply(position: Position): Boolean {
    if (!accepts(position)) return false
    return prefs.edit().putInt("position", position.coordinates.getValue("demo-axis").toInt()).commit() && capture() == position
  }
  fun configure(gear: String, brake: Boolean, freshness: String, position: Int) {
    prefs.edit().putString("gear", gear).putBoolean("brake", brake).putString("freshness", freshness).putInt("position", position).commit()
  }
  fun gear() = prefs.getString("gear", "P")!!
  fun brake() = prefs.getBoolean("brake", true)
  fun freshness() = prefs.getString("freshness", "Fresh")!!
  fun position() = prefs.getInt("position", 40)
}

enum class RecallOrigin { CARD, PANEL, CHILD_LOCK, WIDGET, EDITOR }

object Vehicle {
  internal val progress=androidx.compose.runtime.mutableStateOf<String?>(null)
  private val recallWorker=java.util.concurrent.Executors.newSingleThreadExecutor()
  private val inFlight=java.util.concurrent.atomic.AtomicBoolean(false)
  fun requestRecall(context: Context,preset: Preset,axes: Set<String>?=null,origin: RecallOrigin=RecallOrigin.CARD,done: (RecallResult)->Unit) {
    if(SeatMotionState.operations.moving() || !inFlight.compareAndSet(false,true)) { done(RecallResult(false,"A seat request is already running"));return }
    SeatMotionState.progress="Checking position"
    SeatMotionState.origin=origin
    progress.value=SeatMotionState.progress
    HomeVisibilityService.instance?.updateLoad()
    val app=context.applicationContext
    val requestedAt=SystemClock.elapsedRealtime()
    val token=SeatMotionState.token()
    recallWorker.execute {
      val result=try { recall(app,preset,axes,requestedAt,origin,token) } catch(_:Throwable) { RecallResult(false,"Load interrupted. Check physical controls.") } finally { SeatMotionState.origin=null;SeatMotionState.progress="" }
      android.os.Handler(android.os.Looper.getMainLooper()).post { inFlight.set(false);progress.value=null;HomeVisibilityService.instance?.updateLoad();done(result) }
    }
  }
  internal fun report(label:String) {
    SeatMotionState.progress=label
    android.os.Handler(android.os.Looper.getMainLooper()).post {
      if(loading()) { progress.value=SeatMotionState.progress;HomeVisibilityService.instance?.updateLoad() }
    }
  }
  fun loading()=inFlight.get()
  fun moving()=inFlight.get() || SeatMotionState.operations.moving()
  fun cancel() {
    SeatMotionState.cancel()
    if(loading()) report("Stopping…")
  }
  fun adapter(context: Context): VehicleAdapter = if (BuildConfig.DEMO) DemoVehicle(context) else LiveVehicle(context)
  fun recall(context: Context, preset: Preset,axes: Set<String>?=null,requestedAt: Long=SystemClock.elapsedRealtime(),origin: RecallOrigin=RecallOrigin.CARD,token:Long=SeatMotionState.token()): RecallResult {
    val trace=java.util.UUID.randomUUID().toString()
    if (!BuildConfig.DEMO) {
      SeatDiagnostics.event(context,trace,"request origin=$origin presetId=${preset.id} capturedAtWallMs=${preset.capturedAtMs} requestedAtMs=$requestedAt axes=${axes ?: "all"}")
      SeatDiagnostics.event(context,trace,SeatDiagnostics.position("requested",preset.position))
    }
    val result=runCatching {
      if (!StorageAccess.unlocked(context)) return@runCatching RecallResult(false, "Storage is not ready")
      if (!BuildConfig.DEMO && !SeatControl.enabled(context)) return@runCatching RecallResult(false,"Enable Seat movement in Settings first")
      val store=PresetStore(context)
      val value=if(store.storageMessage()!=null) RecallResult(false,"Review preset storage in Settings before use")
        else if(!BuildConfig.DEMO && store.all().none { it==preset }) RecallResult(false,"Preset changed. Select it again.")
        else if(!BuildConfig.DEMO && (preset.position?.let { PositionFeedback.accepts(it) }!=true)) RecallResult(false,"Hold the preset card to record it again with typed feedback")
        else RecallController(if(BuildConfig.DEMO) adapter(context) else LiveVehicle(context,axes,requestedAt,trace,origin,token),SystemClock::elapsedRealtime).recall(preset)
      runCatching { store.result=value.message }
      runCatching { PresetWidget.refresh(context) }
      value
    }.getOrElse {
      if(!BuildConfig.DEMO) SeatDiagnostics.event(context,trace,"failure="+SeatDiagnostics.failure(it))
      RecallResult(false,"Recall unavailable")
    }
    if(!BuildConfig.DEMO) SeatDiagnostics.event(context,trace,"result allowed=${result.allowed} message=${result.message} finishedAtMs=${SystemClock.elapsedRealtime()}")
    return result
  }
}
