package dev.lua.seatpreset

import org.junit.Assert.*
import org.junit.Test

class HeldRecallTest {
  private val seat=PositionFeedback.seatAxes
  private val mirror=MirrorTrialCommand.axes
  private val all=seat+mirror
  private class Rig:HeldRecall.Port {
    var time=1000L
    var enabled=true
    var park:Gear?=Gear.P
    var brake:Boolean?=true
    var speed:Double?=null
    var lag=0L
    var direction=0
    var held=""
    var presses=0
    var signedStep=1.0
    var reads=0
    var tick:()->Unit={}
    var onSignal:(Int)->Unit={}
    var onRead:()->Unit={}
    val raw=PositionFeedback.properties.keys.associateWith { 50.0 }.toMutableMap()
    val stamps=raw.keys.associateWith { 100L }.toMutableMap()
    val calls=mutableListOf<Pair<String,Int>>()
    val logs=mutableListOf<String>()
    val profile=PositionFeedback.seatAxes.associateWith { 1 }.toMutableMap()
    override fun now()=time
    override fun waitMs(ms:Long) {
      time+=ms
      if(direction!=0 && time%100<ms) {
        val increasing=if(held in MirrorTrialCommand.axes) 2 else profile.getValue(held)
        raw[held]=raw.getValue(held)+if(direction==increasing) signedStep else -signedStep
        stamps[held]=stamps.getValue(held)+1
      }
      tick()
    }
    override fun active()=enabled
    override fun latest()=HeldRecall.Frame(time-lag,time,VehicleSnapshot(park,brake,speed,time),raw.toMap())
    override fun typed():Map<String,PositionFeedback.Sample> {
      assertEquals("blocking read during hold",0,direction)
      reads++;onRead()
      return raw.mapValues { (k,v)->PositionFeedback.Sample(v,stamps.getValue(k)) }
    }
    override fun signal(axis:String,direction:Int) {
      calls+=axis to direction
      if(direction!=0) presses++
      held=axis;this.direction=direction;onSignal(direction)
    }
    override fun audit(line:String) { assertEquals("disk log during hold",0,direction);logs+=line }
    override fun progress(label:String) { assertEquals(0,direction) }
    fun run(target:Map<String,Double> = mapOf("height" to 58.0),request:Long=1000L)=HeldRecall.run(this,target,profile,request,0)
  }
  @Test fun oneUninterruptedHoldPerAxisWithRealMirrorPolarity() {
    for(goal in listOf(42.0,58.0)) {
      val r=Rig()
      assertEquals(all,r.run(all.associateWith { goal }).toList())
      assertEquals(all,r.calls.filter { it.second==0 }.map { it.first })
      for(axis in all) {
        val calls=r.calls.filter { it.first==axis }.map { it.second }
        assertTrue(calls.size>=3)
        assertEquals(0,calls.last())
        val expected=if((axis in seat)==(goal>50)) 1 else 2
        assertTrue(calls.dropLast(1).all { it==expected })
        assertTrue(r.logs.any { "settled axis=$axis" in it })
      }
    }
  }
  @Test fun mirrorsOnlyAndSeatOnlyNeverCross() {
    val r=Rig();r.run(mirror.associateWith { 46.0 });assertTrue(r.calls.all { it.first in mirror })
    val s=Rig();mirror.forEach { s.raw.remove(it) };s.run();assertTrue(s.calls.all { it.first in seat })
  }
  @Test fun acceptsPolarityProfileWithoutLearningOrReversing() {
    val r=Rig();r.profile["height"]=2;r.run();assertEquals(2,r.calls.first().second)
  }
  @Test fun nearEnoughAndAlreadyMatchedDoNotWakeMotor() {
    val r=Rig();assertTrue(r.run(mapOf("height" to 51.0,"horizontal" to 50.0)).isEmpty());assertTrue(r.calls.isEmpty())
  }
  @Test fun invalidRequestAndMissingMirrorsFailBeforePress() {
    for(t in listOf(mapOf("mirror.left.x" to 55.0),mapOf("height" to Double.NaN),mapOf("fold" to 25.0))) {
      val r=Rig();assertThrows(IllegalArgumentException::class.java) { r.run(t) };assertTrue(r.calls.isEmpty())
    }
    val r=Rig();r.raw.remove(mirror.last())
    assertThrows(IllegalStateException::class.java) { r.run(all.associateWith { 55.0 }) };assertTrue(r.calls.isEmpty())
  }
  @Test fun expiredFutureLateAndMovingBaselineBlock() {
    repeat(6) { i ->
      val r=Rig()
      r.tick={ when(i) { 0->r.lag=151;1->r.raw["backrest"]=52.0;2->r.lag=-1;3->r.brake=null } }
      assertThrows(IllegalStateException::class.java) { r.run(request=when(i) {4->1200;5->-1;else->1000}) }
      assertTrue(r.calls.isEmpty())
    }
  }
  @Test fun everyLossDuringMotionReleasesAndStops() {
    repeat(10) { i->
      val r=Rig()
      r.tick={ if(r.presses>0) when(i) {
        0->r.enabled=false;1->r.park=Gear.D;2->r.brake=false;3->r.speed=1.0;4->r.lag=200
        5->r.raw["height"]=Double.NaN;6->r.raw["horizontal"]=52.0;7->r.park=null;8->r.brake=null;9->r.raw["height"]=0.0
      } }
      assertThrows(IllegalStateException::class.java) { r.run() }
      assertEquals(listOf(1,0),r.calls.map { it.second })
    }
  }
  @Test fun stallAwayOvershootAndTimeoutNeverReverse() {
    for(step in listOf(0.0,-1.0,20.0,.01)) {
      val r=Rig();r.signedStep=step
      assertThrows(IllegalStateException::class.java) { r.run() }
      assertEquals(0,r.calls.last().second);assertFalse(r.calls.any { it.second==2 })
      if(step==0.0) assertEquals(1,r.presses)
      assertTrue(r.time<=7050)
    }
  }
  @Test fun uncertainStartRenewalAndReleaseCannotContinue() {
    for(n in 1..3) {
      val r=Rig()
      r.onSignal={ if(if(n==3) it==0 else it!=0 && r.presses==n) error("injected") }
      assertThrows(IllegalStateException::class.java) { r.run(seat.associateWith { 60.0 }) }
      assertEquals(0,r.calls.last().second);assertEquals(1,r.calls.count { it.second==0 })
      assertTrue(r.calls.all { it.first==seat.first() })
    }
  }
  @Test fun settlementRejectsLostEligibilityStaleCacheDriftAndCoupling() {
    repeat(5) { i->
      val r=Rig()
      r.onRead={ if(r.reads==2) when(i) {
        0->r.enabled=false;1->r.stamps["height"]=100;2->r.raw["height"]=65.0
        3->r.raw["backrest"]=51.0
      } else if(i==4 && r.reads==3) r.raw["height"]=58.0 }
      assertThrows(IllegalStateException::class.java) { r.run() }
      assertEquals(1,r.calls.count { it.second==0 })
    }
  }
  @Test fun optionalDoorNeverBecomesClosedOnLostFeedback() {
    val d=DriverDoorGuard()
    assertTrue(d.checkState(null));assertTrue(d.checkState(255))
    assertTrue(d.checkState(0));assertFalse(d.checkState(null));assertFalse(d.checkState(-1))
    assertFalse(d.checkState(1));assertFalse(DriverDoorGuard().checkState(1))
  }
  @Test fun jumpAndLateReadCannotStartAnotherAxis() {
    repeat(2) { mode ->
      val r=Rig()
      if(mode==0) r.signedStep=12.0 else r.onRead={ if(r.reads==2) r.time+=2000 }
      assertThrows(IllegalStateException::class.java) { r.run(seat.associateWith { 62.0 }) }
      assertEquals(listOf("horizontal"),r.calls.filter { it.second==0 }.map { it.first })
    }
  }
  @Test fun releaseOnEveryAxisSurvivesCancellation() {
    for(selected in all) {
      val r=Rig()
      r.tick={ if(r.held==selected && r.direction!=0) r.enabled=false }
      assertThrows(IllegalStateException::class.java) { r.run(all.associateWith { 55.0 }) }
      assertEquals(selected to 0,r.calls.last())
      assertEquals(all.take(all.indexOf(selected)+1),r.calls.filter { it.second==0 }.map { it.first })
    }
  }
  @Test fun transientSettlingChangeStopsBeforeTheNextAxis() {
    for(axis in listOf("horizontal","height")) {
      val r=Rig()
      r.tick={ if(r.held=="horizontal" && r.direction==0) r.raw[axis]=50.0+if(axis=="height") 1 else 0 }
      assertThrows(IllegalStateException::class.java) { r.run(seat.associateWith { 56.0 }) }
      assertTrue(r.calls.all { it.first=="horizontal" })
    }
  }
}
