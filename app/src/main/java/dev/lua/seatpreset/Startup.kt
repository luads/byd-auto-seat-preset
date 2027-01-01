package dev.lua.seatpreset

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

class SeatApp : Application() {
  override fun onCreate() {
    super.onCreate()
    Startup.start(this)
    runCatching { registerReceiver(object : BroadcastReceiver() {
      override fun onReceive(context:Context,intent:Intent) {
        if(intent.action==Intent.ACTION_SCREEN_OFF) {
          Vehicle.cancel()
          HomeVisibilityService.instance?.suspendDashboard()
          return
        }
        val reason=when(intent.action) {
          Intent.ACTION_USER_UNLOCKED -> "unlock"
          Intent.ACTION_USER_PRESENT -> "present"
          else -> "wake"
        }
        Startup.watch(context)
        HomeVisibilityService.instance?.resumeDashboard(reason)
      }
    }, IntentFilter().apply {
      addAction(Intent.ACTION_USER_UNLOCKED)
      addAction(Intent.ACTION_SCREEN_ON)
      addAction(Intent.ACTION_SCREEN_OFF)
      addAction(Intent.ACTION_USER_PRESENT)
    }) }
  }
}

@android.annotation.SuppressLint("ApplySharedPref")
object Startup {
  private val worker = Executors.newSingleThreadExecutor()
  private val gate = RetryGate()
  private val lock = Any()
  private val choice = RecoveryChoice()
  @Volatile internal var times = StartupTimes(SystemClock.elapsedRealtime())
  @Volatile var tcpAvailable: Boolean? = null; private set
  @Volatile var adbAuthenticated: Boolean? = null; internal set
  // The live adapter still has no validated OEM getter binding.
  val oemGetterReady: Boolean? get() = null
  private val reads = DeferredReadWork()
  private var widgetPending = true
  private fun boot(context: Context) = context.createDeviceProtectedStorageContext().getSharedPreferences("startup-bootstrap", Context.MODE_PRIVATE)
  private fun policy(context: Context): Boolean? = runCatching { choice.read {
    val p = boot(context); if (p.contains("reopen-adb")) p.getBoolean("reopen-adb", false) else null
  } }.getOrNull()
  private fun persist(context: Context, value: Boolean): Boolean {
    choice.save(value) { boot(context).edit().putBoolean("reopen-adb", it).commit() }
    return true
  }
  private fun migrate(context: Context) = synchronized(lock) {
    choice.retry { boot(context).edit().putBoolean("reopen-adb", it).commit() }
    StartupPolicy.migrate(StorageAccess.unlocked(context), {
      val p = boot(context)
      if (p.contains("reopen-adb")) p.getBoolean("reopen-adb", false) else null
    }, {
      val p = StorageAccess.prefs(context, "startup")
      if (p.contains("reopen-adb")) p.getBoolean("reopen-adb", false) else null
    }, { persist(context, it) })
  }
  fun enabled(context: Context) = policy(context) == true
  fun setEnabled(context: Context, enabled: Boolean) = synchronized(lock) {
    // DP is authoritative, including opt-out. Never overwrite it from the legacy CE mirror.
    persist(context, enabled)
    retry(context)
  }
  fun canWrite(context: Context) = context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED
  private fun port(): Boolean? = try {
    Socket().use { it.connect(InetSocketAddress("127.0.0.1", 5555), 400); true }
  } catch (_: java.net.ConnectException) { false } catch (_: Exception) { null }
  private fun recover(context: Context): String = synchronized(lock) {
    val armed = policy(context)
    if (armed != true) return if (armed == false) "ADB startup disabled" else "ADB startup choice unknown"
    if (!canWrite(context)) return "ADB startup needs the one-time permission grant"
    val open = port(); tcpAvailable = open
    if (open != false) return if (open == true) "ADB port already open" else "ADB port availability unknown"
    val adb = runCatching { Settings.Global.getString(context.contentResolver, "adb_enabled") }.getOrNull()
    val wifi = runCatching { Settings.Global.getString(context.contentResolver, "adb_wifi_enabled") }.getOrNull()
    if (!StartupPolicy.needsReassert(armed, open, true, adb, wifi)) return "ADB settings not known to be cleared"
    return listOf("adb_enabled" to adb, "adb_wifi_enabled" to wifi).filter { it.second == "0" }.joinToString(" · ") { (key, _) ->
      check(Settings.Global.putInt(context.contentResolver, key, 1)) { "Setting persistence failed" }
      check(Settings.Global.getString(context.contentResolver, key) == "1") { "Setting verification failed" }
      "$key=0→1"
    }
  }
  // UI callers never do a socket connect on the main thread.
  fun reopen(context: Context): String { retry(context); return "Startup check requested" }
  // BYD startup manager can disable this receiver independently of our own switches.
  // Default manifest state says nothing about the OEM allowing a cold start.
  fun bootReceiver(context:Context):Boolean?=runCatching {
    val component=android.content.ComponentName(context,StartupReceiver::class.java)
    when(context.packageManager.getComponentEnabledSetting(component)) {
      PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
      PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
      PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
      PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
      else -> null
    }
  }.getOrNull()
  fun start(context: Context) {
    times = StartupTimes(SystemClock.elapsedRealtime())
    WidgetDiagnostics.record(context, "process started up=${times.processStartedAtMs} receiverOverride=${bootReceiver(context)}")
    reads.offer("channel-ready") { WidgetDiagnostics.record(context, "ADB authentication verified") }
    watch(context)
  }
  private val main by lazy { Handler(Looper.getMainLooper()) }
  private var watching:Runnable?=null
  // Reuse the passive boot window after suspend. One pending callback at most.
  fun watch(context:Context) {
    val app=context.applicationContext
    retry(app)
    watching?.let { main.removeCallbacks(it) }
    val deadline=SystemClock.elapsedRealtime()+120_000L
    var checkedObserver=false
    watching=object:Runnable {
      override fun run() {
        if(SystemClock.elapsedRealtime()>=deadline) return
        if(!(app.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive) return
        retry(app)
        val service=HomeVisibilityService.instance
        if(service!=null) service.onStartupTick()
        else if(!checkedObserver && deadline-SystemClock.elapsedRealtime()<=105_000L) runCatching {
          checkedObserver=true
          val panel=HomePanelSettings(app)
          if(panel.enabled || ChildBindings(app).enabled)
            WidgetDiagnostics.record(app,"home observer disconnected enrolled=${panel.observerEnabled()}")
        }
        main.postDelayed(this,5_000)
      }
    }.also { main.postDelayed(it,5_000) }
  }
  fun retry(context: Context) {
    if (!gate.request()) return
    val app = context.applicationContext
    worker.execute {
      do {
        fun safe(action: String, block: () -> Unit) {
          runCatching(block).onFailure { WidgetDiagnostics.record(app, "$action deferred ${it.javaClass.simpleName}") }
        }
        safe("policy") { migrate(app) }
        safe("recovery") {
          val status = recover(app)
          if (StorageAccess.unlocked(app)) {
            val store = PresetStore(app)
            if (store.startup != status) store.startup = status
          }
        }
        if (StorageAccess.unlocked(app)) {
          safe("storage") {
            // A successful CE read, not merely UserManager, marks storage-ready.
            StorageAccess.prefs(app, "seat-presets-v1").all
            if (times.storageReadyAtMs == null) {
              times.storageReady(SystemClock.elapsedRealtime())
              WidgetDiagnostics.record(app, "storage ready up=${times.storageReadyAtMs}")
            }
          }
          safe("update-result") { SilentUpdater.resolve(app) }
          safe("updates") { SilentUpdater.onNaturalTick(app) }
          safe("public-log") { WidgetDiagnostics.flush(app) }
          safe("private-log") { PrivateDiagnostics.flush(app) }
          safe("authentication") {
            adbAuthenticated = null
            tcpAvailable = port()
            if (tcpAvailable == true) adbAuthenticated = PresetChannel.authenticateExisting(app)
            else adbAuthenticated = null
            reads.retry(true, adbAuthenticated)
          }
          safe("widget") {
            if (widgetPending) { PresetWidget.refresh(app); widgetPending = false }
          }
        }
      } while (gate.finish())
    }
  }
}
