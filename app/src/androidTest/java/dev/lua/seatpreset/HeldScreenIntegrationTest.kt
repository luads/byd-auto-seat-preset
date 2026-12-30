package dev.lua.seatpreset

import android.content.Intent
import android.test.InstrumentationTestCase
import android.view.accessibility.AccessibilityNodeInfo


/** Emulator-only UI fixture, foreign source and movement disabled. Restore existing data exactly. */
class HeldScreenIntegrationTest:InstrumentationTestCase() {
  private fun find(n:AccessibilityNodeInfo?,text:String):AccessibilityNodeInfo? {
    if(n==null) return null
    if(n.text?.toString()==text) return n
    repeat(n.childCount) { find(n.getChild(it),text)?.let { child->return child } }
    return null
  }
  private fun waitFor(text:String):AccessibilityNodeInfo {
    repeat(70) {
      find(instrumentation.uiAutomation.rootInActiveWindow,text)?.let { return it }
      Thread.sleep(100)
    }
    error("Missing UI label $text")
  }
  private fun tap(text:String) {
    var node=waitFor(text)
    while(!node.isClickable) node=checkNotNull(node.parent)
    assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
  }
  fun testMirrorOptionsAndBlockedLoad() {
    check(android.os.Build.HARDWARE in setOf("ranchu","goldfish"))
    val app=instrumentation.targetContext
    check(!BuildConfig.DEMO && !SeatControl.enabled(app))
    val store=PresetStore(app)
    check(store.storageMessage()==null)
    val old=store.exportDocument()
    val result=store.result
    val previous=java.io.File(app.filesDir,"presets.previous.json")
    val backup=if(previous.exists()) previous.readBytes() else null
    val first=store.favourites().first()
    val position=Position(PositionFeedback.properties.keys.associateWith { 50.0 },"ui-fixture",PositionFeedback.FORMAT,
      PositionFeedback.properties.keys.associateWith { CoordinateEvidence(PositionFeedback.route(it),2000,100) })
    try {
      store.save(store.all().map { if(it==first) it.copy(position=position) else it })
      val activity=instrumentation.startActivitySync(Intent(app,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      try {
        tap("Mirrors")
        waitFor("Seat and mirrors")
        waitFor("Mirrors only")
        Thread.sleep(900)
        tap("Cancel")
        waitFor("Mirrors")
        assertEquals(result,store.result)
        tap("Mirrors")
        tap("Mirrors only")
        waitFor("Mirrors")
        Thread.sleep(500)
        assertFalse(Vehicle.loading())
        val log=PrivateDiagnostics.report(app)
        assertTrue(log.contains("origin=EDITOR") && log.contains("Enable Seat movement in Settings first"))
        val incompatible=RecallController(UnsupportedVehicle()) { 1000 }.recall(first.copy(position=position))
        assertFalse(incompatible.allowed)
        assertFalse(SeatControl.enabled(app))
        assertEquals(position,store.favourites().first().position)
      } finally { instrumentation.runOnMainSync { activity.finish() } }
    } finally {
      store.importDocument(old)
      if(backup!=null) previous.writeBytes(backup) else previous.delete()
      store.result=result
      assertEquals(old,store.exportDocument())
    }
  }
}
