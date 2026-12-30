package dev.lua.seatpreset

import kotlin.math.abs

/** One uninterrupted press per changed axis. Only the worker owning this run can signal. */
internal object HeldRecall {
  private const val LEAD = 1.0
  const val TOLERANCE = 1.5
  const val MAX_FRAME_MS = 150L
  const val MAX_HOLD_MS = 6_000L
  const val MAX_LOAD_MS = 30_000L
  private const val STALL_MS = 450L
  private const val REFRESH_MS = 300L
  private const val SETTLE_MS = 600L
  private val seat = PositionFeedback.seatAxes
  private val mirrors = MirrorTrialCommand.axes
  data class Frame(val began:Long, val ended:Long, val state:VehicleSnapshot, val values:Map<String,Double>)
  interface Port {
    fun now():Long
    fun waitMs(ms:Long)
    fun active():Boolean
    fun latest():Frame
    fun typed():Map<String,PositionFeedback.Sample>
    fun signal(axis:String, direction:Int)
    fun audit(line:String)
    fun progress(label:String)
  }

  fun run(p:Port, target:Map<String,Double>, profile:Map<String,Int>, requested:Long, pause:Long):Set<String> {
    val includeMirrors = mirrors.any { it in target }
    val watched = if(includeMirrors) seat + mirrors else seat
    require(target.isNotEmpty() && target.all { (k,v) -> k in watched && v in 0.0..100.0 })
    require(!includeMirrors || target.keys.containsAll(mirrors))
    require(SeatCommandPause.valid(pause))
    val increasing = target.keys.associateWith { axis ->
      if(axis in mirrors) 2 else profile.getValue(axis).also { require(it in 1..2) }
    }
    val moved = linkedSetOf<String>()
    var signals = 0
    var lastSample = -1L
    var started:Long? = null
    fun guard():Frame {
      val f = p.latest()
      check(p.active()) { "Load cancelled" }
      val now = p.now()
      val at = started
      if(at == null) check(requested >= 0 && now-requested in 0..RecallPolicy.MAX_AGE_MS) { "Request expired" }
      else check(now-at in 0..MAX_LOAD_MS) { "Load time limit reached" }
      check(f.began >= 0 && f.began >= lastSample && f.began <= f.ended && f.ended <= now && now-f.began <= MAX_FRAME_MS) { "Position feedback is late" }
      lastSample = f.began
      RecallPolicy.blockReason(f.state,now)?.let { error(it) }
      check(f.state.sampledAtMs!! in f.began..f.ended) { "Park check is stale" }
      check(watched.all { f.values[it]?.let { v -> v in 0.0..100.0 } == true }) { "Position feedback unavailable" }
      return f
    }
    fun typed():Map<String,PositionFeedback.Sample> {
      val values = p.typed()
      check(watched.all { values[it]?.let { v -> v.value in 0.0..100.0 && v.cacheAtNs > 0 } == true }) { "Incomplete typed feedback" }
      return values
    }
    fun agrees(f:Frame, ref:Map<String,PositionFeedback.Sample>) {
      check(watched.all { abs(f.values.getValue(it)-ref.getValue(it).value) < .01 }) { "Position readings disagree or are still changing" }
    }
    var current = typed()
    val baseline = guard()
    p.audit("preflight direct=${baseline.values} gear=${baseline.state.gear} brake=${baseline.state.parkingBrake} scanMs=${baseline.ended-baseline.began}")
    agrees(baseline,current)
    // A second independent SDK scan rejects an existing move before sending anything.
    while(guard().began <= baseline.ended) p.waitMs(10)
    agrees(guard(),current)
    for(axis in watched.filter { it in target }) {
      val from = current.getValue(axis)
      val goal = target.getValue(axis)
      val delta = goal-from.value
      if(abs(delta) <= TOLERANCE) continue
      val sign = if(delta > 0) 1 else -1
      val direction = if(sign > 0) increasing.getValue(axis) else 3-increasing.getValue(axis)
      val action = if(axis in mirrors) MirrorTrialCommand.action(axis,direction) else direction
      val label = when(axis) {
        "horizontal" -> "Fore / aft"
        "height" -> "Height"
        "backrest" -> "Backrest"
        else -> MirrorTrialCommand.labels[mirrors.indexOf(axis)]
      }
      p.progress(label)
      p.audit("prepare axis=$axis mode=held from=${from.value} target=$goal action=$action release=0")
      check(signals < 48) { "Load signal limit reached" }
      agrees(guard(),current)
      var previous = from.value
      val begin = p.now()
      if(started == null) started = begin
      moved += axis
      var progressAt = begin
      var sentAt = begin
      var lastPressValue = previous
      var refreshes = 0
      var reads = 0
      var worstAge = 0L
      var lastFrame:Frame? = null
      val samples = StringBuilder()
      var released:Long
      try {
        signals++
        p.signal(axis,direction)
        while(true) {
          val frame = guard()
          val now = p.now()
          check(now-begin in 0 until MAX_HOLD_MS) { "$label hold limit reached" }
          val value = frame.values.getValue(axis)
          reads++
          lastFrame=frame
          worstAge=maxOf(worstAge,now-frame.began)
          if(value != previous && samples.length < 2800) samples.append(" ${frame.ended-begin}ms=$value")
          check(watched.all { it == axis || frame.values[it] == current.getValue(it).value }) { "Another axis changed" }
          check(abs(value-previous)<=10.0) { "$label reading jumped" }
          check((value-previous)*sign >= 0) { "$label moved away from target" }
          val remaining = (goal-value)*sign
          check(remaining >= -TOLERANCE) { "$label passed its target" }
          check(now-progressAt < STALL_MS) { "No advancing $label feedback" }
          if(value != previous) { progressAt=now; previous=value }
          if(remaining <= LEAD) break
          // Renew the same held direction only on measured progress, never restart a stalled axis.
          if(now-sentAt >= REFRESH_MS && value != lastPressValue && now-progressAt<=MAX_FRAME_MS && remaining > LEAD+1) {
            check(refreshes < 20 && signals < 48) { "Signal limit reached" }
            sentAt=now; lastPressValue=value; refreshes++; signals++
            p.signal(axis,direction)
          }
          p.waitMs(20)
        }
      } finally {
        // No disk I/O, synchronous getter, opt-in check or ADB operation before release.
        val result = runCatching { p.signal(axis,0) }
        released = p.now()
        p.audit("release axis=$axis elapsedMs=${released-begin} returned=${result.isSuccess} refreshes=$refreshes checks=$reads worstAgeMs=$worstAge last=${lastFrame?.values} physicalStop=unverified changes=$samples")
        check(result.isSuccess) { "Release failed. Use the physical controls now." }
      }
      val releaseValue=previous
      p.progress("Checking $label")
      while(p.now()-released < maxOf(SETTLE_MS,pause)) {
        val settling=guard().values
        check(watched.all { it==axis || settling[it]==current.getValue(it).value }) { "Another axis changed during settling" }
        val coast=settling.getValue(axis)
        check((coast-previous)*sign>=0 && (goal-coast)*sign >= -TOLERANCE) { "$label changed direction or passed its target after release" }
        previous=coast
        p.waitMs(20)
      }
      val after = typed()
      val next = after.getValue(axis)
      p.audit("settled axis=$axis afterMs=${p.now()-released} atRelease=$releaseValue final=${next.value} target=$goal drift=${next.value-releaseValue} cacheAtNs=${next.cacheAtNs}")
      check(p.now()-released<=pause.coerceAtLeast(SETTLE_MS)+1500L) { "Settled read arrived too late" }
      agrees(guard(),after)
      check(next.cacheAtNs > from.cacheAtNs && (next.value-from.value)*sign > 0) { "$label change could not be verified" }
      check((next.value-previous)*sign >= 0) { "$label reversed after release" }
      check(abs(goal-next.value) <= TOLERANCE) { "$label stopped outside the target range" }
      check(watched.all { it==axis || current.getValue(it).value==after.getValue(it).value }) { "Another axis changed after release" }
      current=after
    }
    guard()
    val final = typed()
    agrees(guard(),final)
    check(watched.all { final.getValue(it).value==current.getValue(it).value } &&
      target.all { (k,v) -> abs(final.getValue(k).value-v)<=TOLERANCE }) { "Final position changed. Check the car." }
    return moved
  }
}

/** The optional right-front door channel may be absent. Once observed, losing it vetoes the load. */
internal class DriverDoorGuard {
  private var available=false
  fun checkState(raw:Int?):Boolean {
    if(raw==0 || raw==1) available=true
    return !available || raw==0
  }
}
