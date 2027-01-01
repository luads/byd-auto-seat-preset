package dev.lua.seatpreset

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.provider.Settings
import android.widget.Toast

/** Window identity only. No node retrieval, event text or key interception. */
class HomeVisibilityService : AccessibilityService() {
  private var panel: View? = null
  private val shortcuts by lazy { ChildShortcutMonitor(this) }
  private var homeVisible = false
  private val resolver=java.util.concurrent.Executors.newSingleThreadExecutor()
  private val resolving=java.util.concurrent.atomic.AtomicBoolean(false)
  private val recovery=PanelRecovery()
  private var destroyed=false
  private var awaitingUnlock=false
  private var subscribed=false
  private val retryFocus=Runnable { recoverFocus() }
  private val handler = android.os.Handler(android.os.Looper.getMainLooper())
  private var previousGear:Int?=null
  private val gearChanges = object : android.database.ContentObserver(handler) {
    override fun onChange(selfChange: Boolean) {
      refreshVehicle()
      val gear=runCatching { GearModeRead.fromJson(Settings.Global.getString(contentResolver,GearModeRead.SETTING)) }.getOrNull()
      if(gear==1 && previousGear!=1 && !homeVisible && !recovery.pending() &&
          !resolving.get() && interactive()) {
        if(knownWindow) verifyTransition() else resumeDashboard("gear")
      }
      previousGear=gear
    }
  }
  private var fading = false
  private var dismissed=false
  fun updateLoad() { if(!fading) panel?.let { FloatingPanelView.update(it) } }
  private val demoChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshVehicle() }
  private lateinit var windows: WindowManager
  private var homePackage: String? = null
  private var homeClass: String? = null
  private var knownWindow=false
  private fun interactive()=runCatching {
    (getSystemService(POWER_SERVICE) as android.os.PowerManager).isInteractive &&
      !(getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked
  }.getOrDefault(false)

  private fun launcher() {
    val home=runCatching { packageManager.resolveActivity(Intent(Intent.ACTION_MAIN)
      .addCategory(Intent.CATEGORY_HOME),android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo }.getOrNull()
    homePackage=home?.packageName
    homeClass=home?.name
  }

  override fun onServiceConnected() {
    super.onServiceConnected()
    windows=getSystemService(WINDOW_SERVICE) as WindowManager
    reference=java.lang.ref.WeakReference(this)
    WidgetDiagnostics.record(this,"home observer connected")
    resumeDashboard("connected")
    Startup.retry(this)
  }

  private fun invalidateFocus() {
    recovery.cancel()
    handler.removeCallbacks(retryFocus)
  }

  fun suspendDashboard() {
    awaitingUnlock=true
    invalidateFocus()
    knownWindow=false
    shortcuts.stop()
    if(SeatMotionState.origin==RecallOrigin.CHILD_LOCK) Vehicle.cancel()
    hide()
  }

  fun onStartupTick() {
    if(awaitingUnlock && interactive()) resumeDashboard("ready") else refreshVehicle()
  }

  fun resumeDashboard(reason:String) {
    if(destroyed || instance!==this) return
    if(!interactive()) { suspendDashboard();return }
    awaitingUnlock=false
    launcher()
    refreshVehicle()
    if(homeVisible && panel!=null) return
    if(reason!="gear") knownWindow=false
    if(knownWindow && !homeVisible) return
    invalidateFocus()
    recovery.begin()
    WidgetDiagnostics.record(this,"home recovery reason=$reason resolved=${homeClass!=null}")
    scheduleFocus()
  }

  // A late event from the outgoing window can arrive just after Home. Hide immediately,
  // then check focus once after the transition. Another event invalidates this check.
  private fun verifyTransition() {
    if(destroyed || !interactive() || dismissed) return
    handler.removeCallbacks(retryFocus)
    recoveryToken=recovery.transition()
    handler.postDelayed(retryFocus,450)
  }

  private var recoveryToken=0L
  private fun scheduleFocus() {
    handler.removeCallbacks(retryFocus)
    val next=recovery.next() ?: return
    recoveryToken=next.first
    handler.postDelayed(retryFocus,next.second)
  }
  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    if(destroyed || instance!==this) return
    if(!interactive()) { suspendDashboard();return }
    awaitingUnlock=false
    shortcuts.refresh()
    if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
    Startup.retry(this)
    runCatching {
      StorageAccess.requireUnlocked(this)
      val pkg = event.packageName?.toString(); val cls = event.className?.toString()
      // Our non-focusable overlay can announce its root without changing the foreground activity.
      if (panel != null && pkg == packageName && cls in setOf("android.widget.LinearLayout", "android.widget.FrameLayout")) return
      invalidateFocus()
      knownWindow=true
      if(homeClass==null) launcher()
      // Some launchers announce only a container, or fire before Home is resolvable.
      // Hide first and require a positive focus reading before showing again.
      if(homeClass==null || cls==null || pkg==null ||
          ((pkg==homePackage || pkg=="com.android.systemui") && cls.startsWith("android.widget."))) {
        hide();knownWindow=false;resumeDashboard("container");return
      }
      val home = HomePanelPolicy.isHome(homePackage, homeClass, pkg, cls)
      val wasHome=homeVisible
      homeVisible = home
      if (home) refreshVehicle() else {
        hide()
        if(wasHome) verifyTransition()
      }
    }.onFailure { hide(); WidgetDiagnostics.record(this, "home observer failed ${it.javaClass.simpleName}") }
  }
  // No view content or app history. The one focus line stays in memory and is never logged.
  private fun recoverFocus() {
    if(destroyed || instance!==this || !interactive()) return
    refreshVehicle()
    val enabled=runCatching { HomePanelSettings(this).enabled }.getOrNull()
    if(enabled==false || dismissed || homeVisible) { invalidateFocus(); return }
    if(enabled==null || !resolving.compareAndSet(false,true)) { scheduleFocus();return }
    launcher()
    val pkg=homePackage
    val cls=homeClass
    val token=recoveryToken
    val finalAttempt=!recovery.pending()
    resolver.execute {
      val focused=runCatching {
        val key=PresetChannel.key(this,firstUse=false) ?: return@runCatching false
        dadb.Dadb.create("127.0.0.1",5555,key,connectTimeout=400,socketTimeout=1500).use { channel ->
          val result=channel.shell("dumpsys window | grep 'mCurrentFocus='")
          result.exitCode==0 && PanelRecovery.focusedHome(result.output,pkg,cls)
        }
      }.getOrDefault(false)
      handler.post {
        resolving.set(false)
        if(destroyed || instance!==this || !recovery.current(token) || !interactive()) return@post
        if(focused) {
          homeVisible=true
          knownWindow=true
          WidgetDiagnostics.record(this,"home focus verified")
          refreshVehicle()
        } else if(finalAttempt) {
          WidgetDiagnostics.record(this,"home recovery ended · focus unconfirmed auth=${Startup.adbAuthenticated}")
        } else scheduleFocus()
      }
    }
  }
  // Home/window callbacks and setting notifications only. No periodic OEM polling.
  fun refreshVehicle() {
    if(destroyed || instance!==this) return
    if(!interactive()) { suspendDashboard();return }
    shortcuts.refresh()
    runCatching {
    StorageAccess.requireUnlocked(this)
    if(!subscribed) {
      if(BuildConfig.DEMO) StorageAccess.prefs(this,"demo-vehicle").registerOnSharedPreferenceChangeListener(demoChanges)
      else contentResolver.registerContentObserver(Settings.Global.getUriFor(GearModeRead.SETTING),false,gearChanges)
      subscribed=true
    }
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
    if(panel!=null && panel?.isAttachedToWindow==false) removePanel()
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
  fun leaveHome() {
    invalidateFocus()
    knownWindow=true
    hide()
  }
  private fun hide(animated: Boolean = false) {
    if(SeatMotionState.origin==RecallOrigin.PANEL) Vehicle.cancel()
    SeatMotionState.panelVisible=false
    if (!animated) homeVisible=false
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
  override fun onUnbind(intent:Intent?):Boolean {
    if(instance===this) reference.clear()
    suspendDashboard()
    return super.onUnbind(intent)
  }
  override fun onInterrupt() {
    suspendDashboard()
    if(interactive()) resumeDashboard("interrupt")
  }
  override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); hide();knownWindow=false;resumeDashboard("display") }
  override fun onDestroy() {
    destroyed=true;invalidateFocus();resolver.shutdownNow();shortcuts.destroy()
    if(instance===this) hide() else panel?.let { runCatching { windows.removeViewImmediate(it) } }
    handler.removeCallbacksAndMessages(null)
    runCatching { if (BuildConfig.DEMO) StorageAccess.prefs(this, "demo-vehicle").unregisterOnSharedPreferenceChangeListener(demoChanges) }
    runCatching { contentResolver.unregisterContentObserver(gearChanges) }; if (instance === this) reference.clear()
    super.onDestroy()
  }
  companion object {
    @Volatile private var reference = java.lang.ref.WeakReference<HomeVisibilityService>(null)
    val instance: HomeVisibilityService? get() = reference.get()
  }
}
