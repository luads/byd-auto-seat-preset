package dev.lua.seatpreset

import org.junit.Assert.*
import org.junit.Test

class PanelRecoveryTest {
  @Test fun onlyTheFocusedLauncherCounts() {
    val row="mCurrentFocus=Window{a123 u0 com.android.launcher3/.home.MainActivity}"
    fun home(text:String)=PanelRecovery.focusedHome(text,"com.android.launcher3","com.android.launcher3.home.MainActivity")
    assertTrue(home(row))
    assertTrue(home(row.replace("/.","/com.android.launcher3.")))
    listOf("",row+"\n"+row,row.replace("mCurrentFocus","mResumedActivity"),
      row.replace(".home.MainActivity",".camera.Camera"),"mCurrentFocus=null",
      "mCurrentFocus=Window{abc u0 NotificationShade}\n"+row.replace("mCurrentFocus","mResumedActivity")
    ).forEach { assertFalse(home(it)) }
  }
  @Test fun lateWindowUsesOneCheckAndNeverRevivesAnOlderObservation() {
    val recovery=PanelRecovery()
    recovery.begin()
    val prior=recovery.next()!!.first
    val once=recovery.transition()
    assertFalse(recovery.current(prior))
    assertTrue(recovery.current(once))
    assertNull(recovery.next())
    recovery.cancel()
    assertFalse(recovery.current(once))
  }
  @Test fun noBackgroundRetriesAfterKnownWindowOrScreenOff() {
    val recovery=PanelRecovery()
    assertNull(recovery.next())
    recovery.begin()
    val old=recovery.next()!!
    assertEquals(0L,old.second)
    recovery.cancel()
    assertFalse(recovery.current(old.first))
    assertNull(recovery.next())
    recovery.begin()
    val attempts=generateSequence { recovery.next() }.toList()
    assertTrue(attempts.size in 2..12)
    assertTrue(attempts.sumOf { it.second } in 60_000L..120_000L)
    assertFalse(recovery.current(old.first))
    assertNull(recovery.next())
  }
}
