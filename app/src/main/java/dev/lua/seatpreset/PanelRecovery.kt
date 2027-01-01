package dev.lua.seatpreset

/** A new foreground event invalidates every in-flight observation of the previous window. */
internal class PanelRecovery {
  private var generation=0L
  private var remaining=0
  fun begin() { generation++;remaining=delays.size }
  fun cancel() { generation++;remaining=0 }
  fun transition():Long { cancel();return generation }
  fun pending()=remaining>0
  fun next():Pair<Long,Long>? {
    if(!pending()) return null
    val delay=delays[delays.size-remaining]
    remaining--
    return generation to delay
  }
  fun current(token:Long)=generation==token
  companion object {
    private val delays=longArrayOf(0,500,1500,3000,5000,10000,20000,30000,40000)

    // A resumed launcher behind a menu, lock screen, dialog or camera is not enough.
    fun focusedHome(raw:String, pkg:String?, cls:String?):Boolean {
      if(pkg.isNullOrBlank() || cls.isNullOrBlank() || raw.length>2048) return false
      val focus=raw.lineSequence().filter { "mCurrentFocus=" in it }.singleOrNull() ?: return false
      val component=Regex("""\bu\d+\s+([a-zA-Z0-9_.]+)/([a-zA-Z0-9_.$]+)[}\s]""")
        .find(focus) ?: return false
      val found=component.groupValues[1]
      val name=component.groupValues[2]
      return HomePanelPolicy.isHome(pkg,cls,found,if(name.startsWith(".")) found+name else name)
    }
  }
}
