package dev.lua.seatpreset
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
class StartupReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED,
        Intent.ACTION_POWER_CONNECTED,"android.intent.action.QUICKBOOT_POWERON","com.byd.action.ACC_ON","com.byd.action.IGN_ON")) return
    WidgetDiagnostics.record(context,"startup event=${intent.action}")
    Startup.watch(context)
    HomeVisibilityService.instance?.resumeDashboard("startup")
  }
}
