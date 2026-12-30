package dev.lua.seatpreset

import android.content.Context
import android.os.SystemClock

/** Independent coordinate recall using native signals with bounded observed feedback. */
internal class LiveVehicle(private val context:Context,private val selectedAxes:Set<String>?=null,
  private val requestedAt:Long=SystemClock.elapsedRealtime(),private val trace:String="live-read",
  private val origin:RecallOrigin=RecallOrigin.CARD,private val token:Long=SeatMotionState.token()):VehicleAdapter {
  private val parkBridge=OemReadBridge(context)
  override val source get()=FeedbackOemBridge.source(context)
  override val coordinateFormat=PositionFeedback.FORMAT
  override val recallValidated get()=SeatControl.enabled(context)
  override var resultMessage:String?=null
    private set
  override fun snapshot():VehicleSnapshot {
    val raw=parkBridge.rawPark()
    val awake=(context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
    val gear=when(raw.first) { 1->Gear.P;2->Gear.R;3->Gear.N;4->Gear.D;else->null }
    val brake=when(raw.second) { 3->true;1->false;else->null }
    return VehicleSnapshot(if(awake) gear else null,if(awake) brake else null,null,SystemClock.elapsedRealtime())
  }
  override fun failed(error:Exception) { SeatDiagnostics.event(context,trace,"failure="+SeatDiagnostics.failure(error)) }
  override fun capture()=parkBridge.seat()
  override fun accepts(position:Position)=position.source==source && PositionFeedback.accepts(position)
  override fun apply(position:Position):Boolean {
    check(accepts(position)) { "Record this preset again using typed position readings" }
    val axes=selectedAxes ?: PositionFeedback.seatAxes.toSet()
    val mirrors=axes.any { it in MirrorTrialCommand.axes }
    require(axes.isNotEmpty() && axes.all { it in PositionFeedback.properties && it in position.coordinates })
    if(mirrors) require(origin==RecallOrigin.EDITOR && axes.containsAll(MirrorTrialCommand.axes)) { "Confirm mirrors in the app" }
    check(SeatMotionState.operations.beginMotion()) { "Another operation is running" }
    try {
      FeedbackOemBridge(context,trace).use { sdk ->
        val target=position.coordinates.filterKeys { it in axes }
        val profile=SeatSignalProfile.read(context,source)
        val pause=SeatControl.minimumPauseMs(context)
        if(axes.any { it in PositionFeedback.seatAxes }) sdk.prepareSignals()
        if(mirrors) sdk.prepareMirrorSignals()
        val read=sdk.bindPositions(mirrors)
        SeatDiagnostics.event(context,trace,"mode=held axes=$axes directionProfile=$profile pauseMs=$pause "+SeatDiagnostics.position("target",position))
        MotionReadings {
          val began=SystemClock.elapsedRealtime()
          val state=snapshot()
          val coordinates=read()
          HeldRecall.Frame(began,SystemClock.elapsedRealtime(),state,coordinates)
        }.use { readings ->
          val port=object:HeldRecall.Port {
            override fun now()=SystemClock.elapsedRealtime()
            override fun waitMs(ms:Long)=Thread.sleep(ms)
            override fun active()=SeatMotionState.current(token) && SeatMotionState.surface(origin,context) && SeatControl.enabled(context)
            override fun latest()=readings.frame()
            override fun typed():Map<String,PositionFeedback.Sample> {
              val start=now()
              val result=sdk.read()
              audit("typed readMs=${now()-start} raw=$result")
              return result
            }
            override fun signal(axis:String,direction:Int) {
              if(direction!=0) check(active()) { "Load cancelled" }
              if(axis in MirrorTrialCommand.axes) sdk.mirrorSignal(axis,direction) else sdk.signal(axis,direction)
            }
            override fun audit(line:String)=SeatDiagnostics.event(context,trace,"$line sampledAtMs=${now()}")
            override fun progress(label:String) { Vehicle.report(label) }
          }
          val moved=try { HeldRecall.run(port,target,profile,requestedAt,pause) } catch(e:Throwable) {
            port.audit("held-stop reason="+SeatDiagnostics.failure(e)+" last="+runCatching { readings.frame() }.getOrNull())
            throw e
          }
          val parts=if(!mirrors) "Seat" else if(axes.size==4) "Mirrors" else "Seat and mirrors"
          resultMessage="$parts · "+(if(moved.isEmpty()) "already in range" else "feedback in range")
          port.audit("feedbackMatch=true moved=$moved physicalCompletion=owner-check")
          return true
        }
      }
    } catch(error:Exception) {
      resultMessage="Load stopped · "+(error.message ?: error.javaClass.simpleName).take(180)
      throw error
    } finally { SeatMotionState.operations.endMotion();SeatMotionState.progress="" }
  }
}
