package dev.lua.seatpreset

import android.view.View

object PanelMotion {
  const val IN_MS = 180L
  const val OUT_MS = 140L
  fun show(view: View) {
    view.animate().cancel(); view.visibility = View.VISIBLE; view.alpha = 0f
    view.isEnabled=true
    view.animate().alpha(1f).setDuration(IN_MS).withEndAction(null).start()
  }
  fun hide(view: View, removed: () -> Unit) {
    view.isEnabled=false
    view.animate().cancel()
    view.animate().alpha(0f).setDuration(OUT_MS).withEndAction(removed).start()
  }
}
