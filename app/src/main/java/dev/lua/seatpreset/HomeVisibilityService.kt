package dev.lua.seatpreset

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.provider.Settings
import android.widget.Toast

/** Window identity only. No node retrieval, event text, key interception or polling. */
class HomeVisibilityService : AccessibilityService() {
  private var panel: View? = null
  private val shortcuts by lazy { ChildShortcutMonitor(this) }
  private var homeVisible = false
  private val resolver=java.util.concurrent.Executors.newSingleThreadExecutor()
  private val resolving=java.util.concurrent.atomic.AtomicBoolean(false)
  private var windowGeneration=0
  private var resolveWanted=false
  private val handler = android.os.Handler(android.os.Looper.getMainLooper())
  private val gearChanges = object : android.database.ContentObserver(handler) {
    override fun onChange(selfChange: Boolean) { refreshVehicle() }
  }
  private var fading = false
  private var dismissed=false
  fun updateLoad() { if(!fading) panel?.let { FloatingPanelView.update(it) } }
  private val demoChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshVehicle() }
  private lateinit var windows: WindowManager
  private var homePackage: String? = null
  private var homeClass: String? = null
  private val screenOff = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) { resolveWanted=false;windowGeneration++;Vehicle.cancel();shortcuts.stop();hide() }
  }
  override fun onServiceConnected() {
    super.onServiceConnected(); reference = java.lang.ref.WeakReference(this)
    windows = getSystemService(WINDOW_SERVICE) as WindowManager
    val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo
    homePackage = home?.packageName; homeClass = home?.name
    registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
    WidgetDiagnostics.record(this, "home observer connected resolved=${home != null}")
    runCatching { if (BuildConfig.DEMO) StorageAccess.prefs(this, "demo-vehicle").registerOnSharedPreferenceChangeListener(demoChanges) }
    runCatching { if (!BuildConfig.DEMO) contentResolver.registerContentObserver(Settings.Global.getUriFor(GearModeRead.SETTING), false, gearChanges) }
    hide()
  }
  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    shortcuts.refresh()
    if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
    Startup.retry(this)
    runCatching {
      StorageAccess.requireUnlocked(this)
      val pkg = event.packageName?.toString(); val cls = event.className?.toString()
      // Our non-focusable overlay can announce its root without changing the foreground activity.
      if (panel != null && pkg == packageName && cls in setOf("android.widget.LinearLayout", "android.widget.FrameLayout")) return
      windowGeneration++
      if(pkg=="com.android.systemui" && cls=="android.widget.RelativeLayout") {
        hide();resolveWanted=true;resolveDashboard();return
      }
      resolveWanted=false
      val home = HomePanelPolicy.isHome(homePackage, homeClass, pkg, cls)
      homeVisible = home
      if (home) refreshVehicle() else hide()
    }.onFailure { hide(); WidgetDiagnostics.record(this, "home observer failed ${it.javaClass.simpleName}") }
  }
  // BYD does not always announce Home again when its global menu is dismissed.
  // Resolve only ambiguous dashboard events, using the existing authorized read-only channel.
  private fun resolveDashboard() {
    if(!resolving.compareAndSet(false,true)) return
    val token=windowGeneration
    resolver.execute {
      val home=runCatching {
        val key=PresetChannel.key(this,firstUse=false) ?: return@runCatching false
        dadb.Dadb.create("127.0.0.1",5555,key,connectTimeout=400,socketTimeout=1500).use { channel ->
          val result=channel.shell("dumpsys activity activities | grep -m 1 'mResumedActivity:'")
          if(result.exitCode!=0) false else {
            val flat=Regex("u[0-9]+ +([^ ]+/[^ ]+)").find(result.output)?.groupValues?.get(1)
            val component=flat?.let { android.content.ComponentName.unflattenFromString(it) }
            HomePanelPolicy.isHome(homePackage,homeClass,component?.packageName,component?.className)
          }
        }
      }.getOrDefault(false)
      handler.post {
        resolving.set(false)
        if(resolveWanted && token==windowGeneration) { homeVisible=home;if(home) refreshVehicle() else hide() }
        else if(resolveWanted) resolveDashboard()
      }
    }
  }
  // Home/window callbacks and setting notifications only. No periodic OEM polling.
  fun refreshVehicle() {
    shortcuts.refresh()
    runCatching {
    StorageAccess.requireUnlocked(this)
    val settings = HomePanelSettings(this)
    val allowed = if (BuildConfig.DEMO) {
      val snapshot=Vehicle.adapter(this).snapshot()
      if(snapshot.gear!=null && snapshot.gear!=Gear.P) dismissed=false
      PanelVisibility.allowed(homeVisible, settings.enabled, snapshot, android.os.SystemClock.elapsedRealtime(), settings.parkOnly)
    } else {
      val power = getSystemService(POWER_SERVICE) as android.os.PowerManager
      val gear = GearModeRead.fromJson(Settings.Global.getString(contentResolver, GearModeRead.SETTING))
      if(gear!=null && gear!=1) dismissed=false
      PanelVisibility.reportedPark(homeVisible, settings.enabled, power.isInteractive, gear)
    }
    // Reported P is enough for visibility, never authorization to move a seat.
    if(!settings.enabled) dismissed=false
    if (!dismissed && Settings.canDrawOverlays(this) && allowed) {
      show()
    } else hide(true)
    }.onFailure { hide(); WidgetDiagnostics.record(this, "panel telemetry failed ${it.javaClass.simpleName}") }
  }
  private fun show() {
    if (panel != null && !fading) return
    if (fading) removePanel()
    val view = FloatingPanelView.create(this, {
      dismissed=true
      Toast.makeText(this,"Hidden until next park",Toast.LENGTH_SHORT).show()
      hide()
    }, { id ->
      val preset = PresetStore(this).all().firstOrNull { it.id == id }
      if (preset != null && SeatMotionState.panelVisible && !Vehicle.moving()) {
        if (BuildConfig.DEMO) Toast.makeText(this, Vehicle.recall(this, preset).message, Toast.LENGTH_LONG).show()
        else Vehicle.requestRecall(this,preset,origin=RecallOrigin.PANEL) { result -> Toast.makeText(this,result.message,Toast.LENGTH_LONG).show() }
      }
    }, previewOnly=false,compact=PanelPlacement.compact(this),resize={
      if(!Vehicle.moving()) runCatching {
        PanelPlacement.setCompact(this,!PanelPlacement.compact(this))
        removePanel();refreshVehicle()
      }.onFailure { Toast.makeText(this,"Could not resize panel",Toast.LENGTH_SHORT).show() }
    })
    val params = PanelPlacement.params(this)
    windows.addView(view, params); panel = view;SeatMotionState.panelVisible=true
    PanelPlacement.draggable(this, view, windows, params)
    PanelMotion.show(view)
    WidgetDiagnostics.record(this, "home panel shown")
  }
  fun hide(animated: Boolean = false) {
    if(SeatMotionState.origin==RecallOrigin.PANEL) Vehicle.cancel()
    SeatMotionState.panelVisible=false
    if (!animated) homeVisible = false
    val view = panel ?: return
    if (!animated) { removePanel(); return }
    if (fading) return
    fading = true
    // Stop every tap immediately, before the visual fade finishes.
    val params = view.layoutParams as WindowManager.LayoutParams
    params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    runCatching { windows.updateViewLayout(view, params) }
    PanelMotion.hide(view) { if (panel === view) removePanel() }
  }
  private fun removePanel() {
    val view = panel
    panel = null; fading = false;SeatMotionState.panelVisible=false
    view?.let { it.animate().cancel(); runCatching { windows.removeViewImmediate(it) }; WidgetDiagnostics.record(this, "home panel hidden") }
  }
  override fun onInterrupt() { hide() }
  override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); hide() }
  override fun onDestroy() {
    resolveWanted=false;windowGeneration++;resolver.shutdownNow();shortcuts.destroy();hide(); handler.removeCallbacksAndMessages(null)
    runCatching { if (BuildConfig.DEMO) StorageAccess.prefs(this, "demo-vehicle").unregisterOnSharedPreferenceChangeListener(demoChanges) }
    runCatching { contentResolver.unregisterContentObserver(gearChanges) }; runCatching { unregisterReceiver(screenOff) }; if (instance === this) reference.clear()
    super.onDestroy()
  }
  companion object {
    private var reference = java.lang.ref.WeakReference<HomeVisibilityService>(null)
    val instance: HomeVisibilityService? get() = reference.get()
  }
}
