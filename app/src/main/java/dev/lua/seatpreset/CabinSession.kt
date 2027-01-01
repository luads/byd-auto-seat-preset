package dev.lua.seatpreset

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.Executors

/** One admitted foreground request, never replayed. The phone app opens last on the UI thread. */
internal class CabinSession(private val activity:Activity) {
  private val app=activity.applicationContext
  private val main=Handler(Looper.getMainLooper())
  private val store=PresetStore(app)
  @Volatile private var epoch=0
  fun cancel() { epoch++ }
  private fun active(token:Int)=token==epoch && !activity.isDestroyed && !activity.isFinishing &&
    activity.hasWindowFocus() && StorageAccess.unlocked(app)

  enum class Job { READ, PHONES, APPLY }
  data class Result(val message:String, val display:Map<DisplayField,Int> = emptyMap(),
    val phones:List<PhoneChoice>?=null,val launch:Intent?=null)

  fun run(preset:Preset,job:Job,done:(Result)->Unit) {
    val token=epoch
    if(!active(token) || Vehicle.loading() || !SeatMotionState.operations.beginMotion()) {
      done(Result("Wait for the current operation, then try again."));return
    }
    val requested=SystemClock.elapsedRealtime()
    val motionToken=SeatMotionState.token()
    val trace="cabin-"+java.util.UUID.randomUUID()
    fun audit(event:String) {
      if(!BuildConfig.DEMO) SeatDiagnostics.event(app,trace,"job=$job $event atMs=${SystemClock.elapsedRealtime()}")
    }
    executor.execute {
      var checkedAt=-1L
      val result=runCatching {
        val vehicle=Vehicle.adapter(app)
        fun guard() {
          check(active(token) && SeatMotionState.current(motionToken))
          val before=SystemClock.elapsedRealtime()
          val snapshot=vehicle.snapshot()
          val now=SystemClock.elapsedRealtime()
          check(now-before<=RecallPolicy.MAX_AGE_MS)
          runCatching { CabinPolicy.guard(requested,now,snapshot,active(token) && SeatMotionState.current(motionToken)) }
            .onFailure { audit("blocked gear=${snapshot.gear} brake=${snapshot.parkingBrake} elapsed=${now-requested}") }
            .getOrThrow()
          checkedAt=before
        }
        check(store.storageMessage()==null && preset in store.all())
        guard()
        if(BuildConfig.DEMO) return@runCatching Result("Demo · preferences only. No vehicle commands.")
        audit("start")
        CabinAccess(app,::audit).use { access ->
          when(job) {
            Job.READ -> {
              val values=mutableMapOf<DisplayField,Int>()
              for(field in DisplayField.values()) {
                guard()
                val value=runCatching { access.read(field) }.onFailure {
                  audit("read=$field unavailable=${it.javaClass.simpleName}")
                }.getOrNull()
                audit("read=$field level=$value")
                if(value!=null) values[field]=value
              }
              guard()
              Result(if(values.isEmpty()) "No display readings. Check seat access and turn on the HUD."
                else if(values.size<4) "Read ${values.size} of 4. Unavailable settings kept their previous values."
                else "Read all four settings. Review before saving.",display=values)
            }
            Job.PHONES -> {
              val choices=access.choices()
              guard()
              audit("pairedCount=${choices.size}")
              Result(if(choices.isEmpty()) "Pair a phone in BYD settings first." else "Choose a paired phone.",phones=choices)
            }
            Job.APPLY -> {
              val profile=preset.cabin
              val skipped=CabinPolicy.apply(profile.display,::guard,access::read,
                { field,value->access.write(field,value,::guard) },{Thread.sleep(500)},::audit).toMutableList()
              val preferred=profile.pairedKey?.let { key ->
                guard()
                runCatching { access.prefer(key,::guard) }.onFailure {
                  audit("pairedRequest=${it.javaClass.simpleName}")
                }.getOrDefault(false)
              }
              if(preferred==false) skipped+="paired device"
              val launch=if(profile.projection==Projection.NONE || preferred==false) null else
                runCatching { access.launcher(profile.projection) }.getOrNull()
              if(profile.projection!=Projection.NONE && launch==null) skipped+=profile.projection.title
              guard()
              audit("unconfirmed=$skipped projection=${profile.projection} launchReady=${launch!=null}")
              Result(if(skipped.isEmpty()) "Driver setup applied." else "Check in BYD settings · ${skipped.joinToString()}",launch=launch)
            }
          }
        }
      }.getOrElse {
        audit("stopped=${it.javaClass.simpleName}")
        Result(when {
          it.message in setOf("Parking brake must be confirmed","Park in P before recalling a preset",
            "Vehicle readings are stale","Vehicle readings unavailable") -> "Select P and apply the parking brake."
          job==Job.PHONES -> "Paired phones unavailable. Choose a projection app or use BYD settings."
          job==Job.READ -> "Could not read settings. Check vehicle access."
          else -> "Setup stopped. Check the display and phone before driving."
        })
      }
      main.post {
        try {
          var message=result.message
          if(result.launch!=null) {
            val fresh=SystemClock.elapsedRealtime()-checkedAt in 0L..500L
            val launched=fresh && active(token) && SeatMotionState.current(motionToken) &&
              runCatching { activity.startActivity(result.launch);true }.getOrDefault(false)
            audit("launchRequested=$launched connectionVerified=false")
            message+=if(launched) " Check the connected phone." else " Projection did not open."
          }
          if(token==epoch && !activity.isDestroyed && !activity.isFinishing) done(result.copy(message=message))
        } finally { SeatMotionState.operations.endMotion() }
      }
    }
  }
  private companion object { val executor=Executors.newSingleThreadExecutor() }
}
