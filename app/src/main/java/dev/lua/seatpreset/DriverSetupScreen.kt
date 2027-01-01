package dev.lua.seatpreset

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun DriverSetupScreen(preset:Preset,draft:CabinProfile,phones:List<PhoneChoice>?,message:String,busy:Boolean,
    change:(CabinProfile)->Unit,back:()->Unit,request:(CabinSession.Job)->Unit,save:()->Unit) {
  val dirty=preset.cabin!=draft
  var discard by remember { mutableStateOf(false) }
  var confirm by remember { mutableStateOf(false) }
  val focused=LocalWindowInfo.current.isWindowFocused
  LaunchedEffect(confirm,focused) {
    if(confirm && focused) kotlinx.coroutines.delay(15_000)
    confirm=false
  }
  val leave:()->Unit = {
    if(confirm) confirm=false else if(dirty) discard=true else back()
  }
  BackHandler { leave() }
  fun update(display:Map<DisplayField,Int> = draft.display,projection:Projection=draft.projection,paired:String?=draft.pairedKey) {
    val next=CabinProfile(display,projection,paired)
    change(next.copy(afterSeat=draft.afterSeat && next.configured()))
    confirm=false
  }
  MaterialTheme(colorScheme=darkColorScheme(background=Canvas,surface=Card,onSurface=Silver,primary=Blue)) {
    Surface(color=Canvas,contentColor=Silver,modifier=Modifier.fillMaxSize()) {
      BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
        val wide=maxWidth>=900.dp
        Column(Modifier.widthIn(max=1280.dp).fillMaxSize().padding(horizontal=if(wide) 32.dp else 16.dp)) {
          Row(Modifier.fillMaxWidth().heightIn(min=94.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) {
              Text(preset.name,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=27.sp,fontWeight=FontWeight.Medium)
              Text("Driver setup · Experimental",color=Blue,fontSize=16.sp)
            }
            TonalAction("Back",onClick=leave)
          }
          Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical=10.dp),
            verticalArrangement=Arrangement.spacedBy(18.dp)) {
            val display:@Composable ()->Unit={
              Section("Displays") {
                if(!BuildConfig.DEMO) TonalAction("Read current settings",Modifier.fillMaxWidth(),!busy) {
                  confirm=false;request(CabinSession.Job.READ)
                }
                for(field in DisplayField.values()) {
                  val value=draft.display[field]
                  var menu by remember { mutableStateOf(false) }
                  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                      horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(field.label,fontSize=18.sp,modifier=Modifier.weight(1f))
                    Box {
                      TonalAction(field.format(value)+"  ▾",Modifier.widthIn(min=154.dp),!busy) { menu=true }
                      DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
                        DropdownMenuItem(text={Text("Leave as is",fontSize=18.sp)},onClick={menu=false;update(draft.display-field)})
                        for(raw in field.range) DropdownMenuItem(
                          text={Text(field.format(raw),fontSize=18.sp,color=if(raw==value) Blue else Silver)},
                          onClick={menu=false;update(draft.display+(field to raw))})
                      }
                    }
                  }
                }
              }
            }
            val phone:@Composable ()->Unit={
              Column(verticalArrangement=Arrangement.spacedBy(18.dp)) {
                Section("Phone") {
                  Text("Open in the car",fontSize=16.sp,color=Muted)
                  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    for(option in Projection.values()) {
                      val selected=option==draft.projection
                      Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if(selected) Blue else Raised)
                        .clickable(enabled=!busy) { update(projection=option) }.heightIn(min=68.dp).padding(6.dp),
                        contentAlignment=Alignment.Center) {
                        Text(option.title,fontSize=16.sp,color=if(selected) Canvas else Silver)
                      }
                    }
                  }
                  if(!BuildConfig.DEMO) {
                    TonalAction(if(draft.pairedKey==null) "Choose paired phone" else "Change paired phone",
                      Modifier.fillMaxWidth(),!busy) { confirm=false;request(CabinSession.Job.PHONES) }
                    phones?.forEach { device ->
                      Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled=!busy) { update(paired=device.key) }
                        .heightIn(min=58.dp),verticalAlignment=Alignment.CenterVertically) {
                        RadioButton(selected=device.key==draft.pairedKey,onClick=null,enabled=!busy)
                        Text(device.label,Modifier.weight(1f).padding(start=12.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
                        if(device.connected) Text("Online",color=Muted)
                      }
                    }
                    if(draft.pairedKey!=null) TextButton(enabled=!busy,onClick={update(paired=null)}) { Text("Remove phone preference") }
                    Text(if(draft.pairedKey!=null) "Sets this phone as BYD’s favourite and requests Bluetooth. An active session may need switching in BYD."
                      else "Opens the projection app. BYD chooses the connected phone.",fontSize=15.sp,color=Muted)
                  }
                }
                Section("When loading") {
                  val enabled=!busy && draft.configured() && !BuildConfig.DEMO
                  Row(Modifier.fillMaxWidth().toggleable(value=draft.afterSeat,enabled=enabled,role=Role.Switch,
                    onValueChange={change(draft.copy(afterSeat=it));confirm=false}).heightIn(min=60.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text("Apply after loading the seat",fontSize=18.sp,modifier=Modifier.weight(1f))
                    Switch(checked=draft.afterSeat,enabled=enabled,onCheckedChange=null)
                  }
                  Text(when {
                    BuildConfig.DEMO -> "The demo only saves preferences."
                    !draft.configured() -> "Choose a display or phone preference first."
                    else -> "Only Load driver applies these. Shortcuts stay seat-only."
                  },color=Muted,fontSize=15.sp)
                }
              }
            }
            if(wide) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(18.dp)) {
              Box(Modifier.weight(1f)) { display() }
              Box(Modifier.weight(1f)) { phone() }
            } else { display();phone() }
          }
          Row(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
            val hint=when {
              confirm -> "Apply ${draft.summary().ifBlank { "settings" }} now? Stay in P with the parking brake on. The seat will stay still."
              message.isNotBlank() -> message
              BuildConfig.DEMO -> "Demo · saves preferences only"
              dirty -> "Save to this driver. No changes to the car yet."
              else -> "Apply while parked. Seat and mirrors stay still."
            }
            Text(hint,modifier=Modifier.weight(1f),color=if(confirm || message.isNotBlank()) Blue else Muted,fontSize=16.sp)
            if(dirty || BuildConfig.DEMO || !draft.configured()) {
              Button(onClick=save,enabled=!busy && dirty,modifier=Modifier.heightIn(min=66.dp)) { Text("Save",fontSize=18.sp) }
            } else if(confirm) {
              Button(onClick={confirm=false;request(CabinSession.Job.APPLY)},enabled=focused && !busy,
                modifier=Modifier.heightIn(min=66.dp)) { Text("Apply now",fontSize=18.sp) }
              TonalAction("Cancel",Modifier.widthIn(min=120.dp)) { confirm=false }
            } else Button(onClick={confirm=true},enabled=!busy,modifier=Modifier.heightIn(min=66.dp)) {
              Text("Apply",fontSize=18.sp)
            }
          }
        }
      }
    }
    if(discard) AlertDialog(onDismissRequest={discard=false},title={Text("Discard unsaved changes?")},
      confirmButton={TextButton(onClick=back) { Text("Discard") }},
      dismissButton={TextButton(onClick={discard=false}) { Text("Keep editing") }})
  }
}

@Composable private fun Section(title:String,body:@Composable ColumnScope.()->Unit) {
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Card).padding(18.dp),
    verticalArrangement=Arrangement.spacedBy(10.dp)) {
    Text(title,fontSize=22.sp,fontWeight=FontWeight.Medium)
    body()
  }
}
