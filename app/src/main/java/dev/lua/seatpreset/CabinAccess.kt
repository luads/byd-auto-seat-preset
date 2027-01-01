package dev.lua.seatpreset

import android.content.*
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import dalvik.system.PathClassLoader
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A short foreground session. Use the installed system's named AIDL interfaces, never
 * transaction numbers from another firmware. No grant, pairing or disconnect operation. */
internal class CabinAccess(private val app:Context, private val audit:(String)->Unit):AutoCloseable {
  private val bindings=mutableListOf<ServiceConnection>()
  private val pm=app.packageManager
  private val intType=Integer.TYPE
  private val text=String::class.java
  private val adapter="com.ts.appservice.caradapter"
  private val dcm="com.ts.car.dcm.dccontroller"
  private val nav="moet_extension_navi_display_mode"

  private fun system(pkg:String):ApplicationInfo {
    StorageAccess.requireUnlocked(app)
    check(!BuildConfig.DEMO)
    return pm.getApplicationInfo(pkg,PackageManager.GET_SHARED_LIBRARY_FILES).also {
      check(it.enabled && it.flags and ApplicationInfo.FLAG_SYSTEM!=0)
    }
  }
  private fun bind(pkg:String,cls:String,action:String?=null):IBinder {
    system(pkg)
    val ready=CountDownLatch(1)
    var result:IBinder?=null
    val connection=object:ServiceConnection {
      override fun onServiceConnected(name:ComponentName,binder:IBinder) {
        if(name.packageName==pkg && name.className==cls) result=binder
        ready.countDown()
      }
      override fun onNullBinding(name:ComponentName) { ready.countDown() }
      override fun onServiceDisconnected(name:ComponentName) { ready.countDown() }
    }
    check(app.bindService(Intent(action).setClassName(pkg,cls),connection,Context.BIND_AUTO_CREATE))
    bindings+=connection
    check(ready.await(1500,TimeUnit.MILLISECONDS))
    return checkNotNull(result)
  }
  private class Api(val type:Class<*>,val service:Any) {
    fun method(name:String,vararg args:Class<*>)=type.getMethod(name,*args)
    fun number(name:String):Int {
      val m=method(name)
      check(m.returnType==Integer.TYPE)
      return m.invoke(service) as Int
    }
  }
  private fun api(loader:ClassLoader,descriptor:String,binder:IBinder):Api {
    check(binder.isBinderAlive && binder.interfaceDescriptor==descriptor)
    val type=Class.forName(descriptor,false,loader)
    val stub=Class.forName(descriptor+"\$Stub",false,loader)
    val service=stub.getMethod("asInterface",IBinder::class.java).invoke(null,binder)
    check(type.isInstance(service))
    return Api(type,checkNotNull(service))
  }
  private val hud get()=hudResult.getOrThrow()
  private val hudResult by lazy { runCatching {
    val loader=PathClassLoader("/system/framework/ts-framework.jar",app.classLoader)
    val base="com.ts.lib.caradapter."
    val desc=base+"ICarAdapterService"
    val root=api(loader,desc,bind(adapter,"$adapter.CarAdapterService",desc))
    val lookup=root.method("getCarAdapterService",text)
    check(lookup.returnType==IBinder::class.java)
    fun child(id:String,type:String)=api(loader,base+type,lookup.invoke(root.service,id) as IBinder)
    val body=child("body","body.ICarBodyService")
    val has=body.method("hasMessage",intType)
    check(has.returnType==intType || has.returnType==java.lang.Boolean.TYPE)
    val supported=has.invoke(body.service,156)
    check(supported==1 || supported==true)
    child("setting","setting.ISettingService")
  } }
  private fun hudName(field:DisplayField):String {
    check(hud.number("getHudState")==1)
    return when(field) {
      DisplayField.HEIGHT -> "HudHeight"
      DisplayField.LIGHT -> "HudBrightness"
      DisplayField.ANGLE -> { check(hud.number("getHudModeParams")==1); "HudRotationAngle" }
      DisplayField.NAV -> error("Not a HUD field")
    }
  }
  fun read(field:DisplayField):Int? {
    val raw=if(field==DisplayField.NAV) Settings.Global.getString(app.contentResolver,nav)?.toIntOrNull()
      else hud.number("get"+hudName(field))
    return raw?.takeIf { it in field.range }
  }
  fun write(field:DisplayField,value:Int,guard:()->Unit) {
    require(value in field.range)
    if(field==DisplayField.NAV) {
      check(Startup.canWrite(app) && read(field)!=null)
      guard()
      check(Settings.Global.putInt(app.contentResolver,nav,value))
      return
    }
    check(app.checkSelfPermission(NativeSeatAccess.PERMISSION)==PackageManager.PERMISSION_GRANTED)
    val method=hud.method("set"+hudName(field),intType)
    check(method.returnType==intType)
    guard()
    val reply=method.invoke(hud.service,value) as Int
    audit("display=$field reply=$reply")
  }

  private val phoneLoader by lazy {
    val info=system(dcm)
    val paths=listOf(info.sourceDir)+info.splitSourceDirs.orEmpty()+info.sharedLibraryFiles.orEmpty()
    PathClassLoader(paths.distinct().joinToString(":"),app.classLoader)
  }
  private val manager by lazy {
    api(phoneLoader,"ts.car.dcm.common.aidl.IConnectionManagementService",
      bind(dcm,"$dcm.connectionmanagerservice.CmService"))
  }
  private class Device(val id:String,val mac:String,val label:String,val favourite:Boolean,val online:Boolean)
  private fun devices():List<Device> {
    fun entries(name:String):Bundle {
      val method=manager.method(name)
      check(method.returnType==Bundle::class.java)
      return (method.invoke(manager.service) as Bundle).apply { classLoader=phoneLoader;check(size()<=128) }
    }
    val all=entries("getDevices")
    val online=entries("getOnlineDevices").keySet()
    return all.keySet().mapNotNull { id ->
      @Suppress("DEPRECATION") val item=all.get(id) ?: return@mapNotNull null
      val cls=item.javaClass
      check(cls.name=="ts.car.dcm.common.data.ConnDevice")
      fun field(name:String)=cls.getField(name).get(item)
      if(field("paired")!=true || id.isBlank()) return@mapNotNull null
      val mac=field("btAddr") as? String ?: return@mapNotNull null
      if(!android.bluetooth.BluetoothAdapter.checkBluetoothAddress(mac.uppercase()) ||
        mac.uppercase() in setOf("00:00:00:00:00:00","02:00:00:00:00:00","FF:FF:FF:FF:FF:FF")) return@mapNotNull null
      val label=(field("friendlyName") as? String).orEmpty().filterNot { it.isISOControl() }.take(32)
      Device(id,mac,label.ifBlank { "Paired device" },field("favorite") as Boolean,id in online)
    }
  }
  @Suppress("ApplySharedPref")
  private val salt by lazy {
    val prefs=StorageAccess.prefs(app,"paired-device")
    prefs.getString("salt",null)?.also { check(it.isNotBlank()) } ?: java.util.UUID.randomUUID().toString().also {
      check(prefs.edit().putString("salt",it).commit())
    }
  }
  private fun key(mac:String):String {
    val key=salt
    return MessageDigest.getInstance("SHA-256").digest((key+":"+mac.uppercase()).toByteArray())
      .joinToString("") { "%02x".format(it) }
  }
  fun choices()=devices().mapIndexed { index,device ->
    PhoneChoice(key(device.mac),"${index+1} · ${device.label}",device.online)
  }
  fun prefer(target:String,guard:()->Unit):Boolean {
    val device=devices().single { key(it.mac)==target }
    val fav=manager.method("setFavoritePhone",text)
    val connect=manager.method("connectBtProfile",text,text,intType)
    check(listOf(fav,connect).all { it.returnType==java.lang.Boolean.TYPE || it.returnType==intType })
    fun accepted(value:Any?)=value==true || value==1
    if(!device.favourite) {
      guard()
      check(accepted(fav.invoke(manager.service,device.id)))
    }
    if(!device.online) {
      guard()
      check(accepted(connect.invoke(manager.service,device.id,device.mac,1)))
      Thread.sleep(600)
    }
    return devices().singleOrNull { key(it.mac)==target }?.let { it.favourite && it.online }==true
  }
  fun launcher(projection:Projection):Intent {
    val pkg=projection.pkg
    system(pkg)
    val launch=checkNotNull(pm.getLaunchIntentForPackage(pkg))
    val component=checkNotNull(launch.component)
    val target=pm.getActivityInfo(component,0)
    check(component.packageName==pkg && target.exported && target.enabled)
    return launch
  }
  override fun close() { bindings.forEach { runCatching { app.unbindService(it) } };bindings.clear() }
}

internal data class PhoneChoice(val key:String,val label:String,val connected:Boolean)
