package dev.lua.seatpreset

import android.content.Context
import android.provider.Settings
import dadb.Dadb

/** Owner-triggered setup for this package only. Never called at boot or on a timer. */
object PanelPermissionSetup {
  fun enable(context: Context): String {
    StorageAccess.requireUnlocked(context)
    val beforeOverlay = Settings.canDrawOverlays(context)
    val beforeWrite = Startup.canWrite(context)
    try {
    // Already-granted access must not depend on another loopback authentication attempt.
    if(beforeOverlay && beforeWrite) {
      // Installers may have granted both permissions without ever creating our local key.
      // Only this explicit action can bootstrap one. A missing channel cannot block Home events.
      runCatching {
        PresetChannel.key(context)
        Startup.adbAuthenticated=PresetChannel.authenticateExisting(context)
      }.onFailure { WidgetDiagnostics.record(context,"focus setup deferred ${it.javaClass.simpleName}") }
    } else run {
      val key = checkNotNull(PresetChannel.key(context))
      Dadb.create("127.0.0.1", 5555, key, connectTimeout = 3_000, socketTimeout = 10_000).use { adb ->
        check(adb.shell("echo seat-preset-ready").exitCode == 0) { "Setup authentication failed" }
        Startup.adbAuthenticated = true
        val own = context.packageName
        require(own in setOf("dev.lua.seatpreset", "dev.lua.seatpreset.demo"))
        if (!beforeOverlay) check(adb.shell("appops set $own SYSTEM_ALERT_WINDOW allow").exitCode == 0) { "Overlay grant failed" }
        if (!beforeWrite) check(adb.shell("pm grant $own android.permission.WRITE_SECURE_SETTINGS").exitCode == 0) { "Startup grant failed" }
      }
    }
    val afterOverlay = Settings.canDrawOverlays(context); val afterWrite = Startup.canWrite(context)
    check(afterOverlay && afterWrite) { "Permission grant could not be verified" }
    val settings=HomePanelSettings(context)
    val shortcutsOnly=!settings.enabled && ChildBindings(context).enabled
    // Only a deliberate reconnect may toggle an enrolled but disconnected observer.
    if(settings.observerEnabled() && HomeVisibilityService.instance==null) {
      settings.setObserver(false)
      try { Thread.sleep(250) } finally { settings.setObserver(true) }
    } else settings.setObserver(true)
    if(!shortcutsOnly) settings.enabled=true
    repeat(20) {
      if(HomeVisibilityService.instance!=null)
        return if(shortcutsOnly) "Shortcuts reconnected. The panel stays off." else "Ready. Return to Home in P."
      Thread.sleep(100)
    }
    return "Waiting for Android. Check BYD auto-start and reconnect if needed."
    } finally {
      WidgetDiagnostics.record(context, "panel setup overlay=$beforeOverlay->${Settings.canDrawOverlays(context)} startup=$beforeWrite->${Startup.canWrite(context)}")
    }
  }
  fun disable(context: Context): String {
    HomePanelSettings(context).enabled = false
    android.os.Handler(android.os.Looper.getMainLooper()).post { HomeVisibilityService.instance?.leaveHome() }
    HomePanelSettings(context).setObserver(false)
    return "Home panel is off. Startup access remains available."
  }
}
