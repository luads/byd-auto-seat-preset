package dev.lua.seatpreset

import android.os.SystemClock

/** A single reader per request. A stuck SDK getter cannot block the signalling thread's release. */
internal class MotionReadings(private val read:()->HeldRecall.Frame): AutoCloseable {
  @Volatile private var running=true
  @Volatile private var latest:HeldRecall.Frame?=null
  @Volatile private var failure:Throwable?=null
  private val reader=Thread({
    try {
      while(running) {
        val frame=read()
        latest=frame
        if(RecallPolicy.blockReason(frame.state,frame.ended)!=null) break
        Thread.sleep((40L-(frame.ended-frame.began)).coerceAtLeast(5L))
      }
    } catch(e:Throwable) { failure=e }
  },"preset-readback").apply { isDaemon=true;start() }

  fun frame():HeldRecall.Frame {
    val start=SystemClock.elapsedRealtime()
    while(latest==null && failure==null && SystemClock.elapsedRealtime()-start<600) Thread.sleep(5)
    failure?.let { throw IllegalStateException(if(it.message?.startsWith("Driver door")==true) "Check the driver door" else "Live position check unavailable",it) }
    return checkNotNull(latest) { "Live position check timed out" }
  }
  override fun close() {
    running=false
    // Keep exclusive ownership until the last SDK call finishes. Never queue a second reader.
    var interrupted=false
    while(reader.isAlive) try { reader.join() } catch(_:InterruptedException) { interrupted=true }
    if(interrupted) Thread.currentThread().interrupt()
  }
}
