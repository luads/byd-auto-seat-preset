@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package dev.lua.seatpreset

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class HomeState(val presets:List<Preset>, val status:String, val result:String, val demoTools:Boolean)

@Composable
internal fun PresetScreen(state:HomeState, settings:()->Unit, add:()->Unit, demo:()->Unit,
    edit:(Preset)->Unit, save:(Preset)->Unit, load:(Preset,Set<String>?)->Unit, driver:(Preset)->Unit) {
  var mirror by remember(state.presets) { mutableStateOf<Preset?>(null) }
  val progress=Vehicle.progress.value
  val busy=progress!=null
  MaterialTheme(colorScheme=darkColorScheme(background=Canvas,surface=Card,onSurface=Silver,primary=Blue)) {
    Surface(color=Canvas,contentColor=Silver,modifier=Modifier.fillMaxSize()) {
      BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
        val wide=maxWidth>=780.dp
        val short=maxHeight<550.dp
        val imageHeight=(maxHeight*.27f).coerceIn(84.dp,220.dp).coerceAtMost((maxHeight-354.dp).coerceAtLeast(72.dp))
        Column(Modifier.widthIn(max=1280.dp).fillMaxSize().padding(horizontal=if(wide) 32.dp else 18.dp)) {
          Row(Modifier.fillMaxWidth().heightIn(min=if(short) 80.dp else 100.dp),
            horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
              Text("Seat Presets",fontSize=28.sp,fontWeight=FontWeight.Medium)
              Text(progress ?: state.status,color=if(busy) Blue else Muted,fontSize=16.sp,lineHeight=21.sp)
            }
            if(busy) {
              Button(onClick={ Vehicle.cancel() },colors=ButtonDefaults.buttonColors(containerColor=Color(0xffffb4a9),contentColor=Canvas),
                shape=RoundedCornerShape(16.dp),modifier=Modifier.widthIn(min=152.dp).heightIn(min=68.dp)) { Text("Stop",fontSize=22.sp) }
            } else TonalAction("Settings",onClick=settings)
          }
          if(busy) LinearProgressIndicator(Modifier.fillMaxWidth(),color=Blue,trackColor=Raised)
          Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top=8.dp,bottom=24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            val columns=if(wide) 2 else 1
            state.presets.chunked(columns).forEachIndexed { row,items ->
              Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(18.dp)) {
                items.forEachIndexed { col,preset ->
                  key(preset.id) {
                    DriverCard(preset,row*columns+col,imageHeight,!busy,Modifier.weight(1f),
                      edit={edit(preset)},save={save(preset)},load={load(preset,null)},
                      mirrors={mirror=preset},driver={driver(preset)})
                  }
                }
                if(wide && items.size==1) Spacer(Modifier.weight(1f))
              }
            }
            if(!busy && state.result.isNotBlank()) {
              Text(state.result,color=Silver,fontSize=17.sp,modifier=Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(16.dp))
            }
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
              TonalAction("Add preset",enabled=!busy,onClick=add)
              if(state.demoTools) TonalAction("Demo controls",enabled=!busy,onClick=demo)
            }
          }
        }
      }
    }
    LaunchedEffect(busy) { if(busy) mirror=null }
    if(!busy) mirror?.let { preset ->
      AlertDialog(onDismissRequest={mirror=null},title={Text("Move mirrors for ${preset.name}?")},
        text={Text("Both mirrors will tilt. Stay in P with the parking brake applied. Keep the physical controls ready and check the view before driving.")},
        confirmButton={
          Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            TonalAction("Mirrors only",Modifier.fillMaxWidth(),!busy) { mirror=null;load(preset,MirrorTrialCommand.axes.toSet()) }
            TonalAction("Seat and mirrors",Modifier.fillMaxWidth(),!busy) { mirror=null;load(preset,PositionFeedback.properties.keys) }
          }
        },dismissButton={TextButton(onClick={mirror=null},modifier=Modifier.heightIn(min=56.dp)) { Text("Cancel") }})
    }
  }
}

@Composable
private fun DriverCard(preset:Preset,slot:Int,imageHeight:Dp,enabled:Boolean,modifier:Modifier,
    edit:()->Unit,save:()->Unit,load:()->Unit,mirrors:()->Unit,driver:()->Unit) {
  val saved=preset.position!=null
  val accent=if(slot==1) Color(0xff8ad4c2) else Color(0xff78beff)
  val canMirror=!BuildConfig.DEMO && preset.position?.let {
    PositionFeedback.accepts(it) && it.coordinates.keys.containsAll(MirrorTrialCommand.axes)
  }==true
  val action=if(!saved) "Save position" else if(!BuildConfig.DEMO && preset.cabin.afterSeat) "Load driver" else "Load seat"
  val shape=RoundedCornerShape(26.dp)
  // Leave the gutters and secondary actions outside the movement hit area.
  val seatTarget=Modifier.combinedClickable(enabled=enabled,role=Role.Button,
    onLongClickLabel="Save current position for ${preset.name}",onLongClick=save,
    onClickLabel="${action} for ${preset.name}",onClick=if(saved) load else save)
  Column(modifier.clip(shape).background(Brush.verticalGradient(listOf(Card,Color(0xff1b2026))))
    .border(1.dp,Border,shape).padding(horizontal=18.dp)) {
    Row(Modifier.fillMaxWidth().padding(top=16.dp),verticalAlignment=Alignment.CenterVertically) {
      Text("%02d".format(slot+1),color=accent,fontWeight=FontWeight.Medium,fontSize=19.sp,
        modifier=Modifier.clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha=.12f)).padding(13.dp))
      Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
        Text(preset.name,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=26.sp,lineHeight=32.sp,fontWeight=FontWeight.Medium)
        Text(if(!saved) "No position saved" else if(canMirror) "Seat and mirrors saved" else "Seat saved",
          color=Muted,fontSize=15.sp,lineHeight=21.sp)
      }
      TextButton(enabled=enabled,onClick=edit,modifier=Modifier.heightIn(min=56.dp)) { Text("Edit",color=Silver,fontSize=17.sp) }
    }
    if(slot<2) {
      Box(Modifier.fillMaxWidth().height(imageHeight).padding(vertical=6.dp),contentAlignment=Alignment.Center) {
        Image(painterResource(R.drawable.seat_matte),preset.name,
          Modifier.fillMaxHeight().aspectRatio(1.4f).clip(RoundedCornerShape(20.dp)).then(seatTarget))
      }
    } else Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
      if(canMirror) TonalAction("Mirrors",Modifier.weight(1f),enabled,onClick=mirrors)
      Box(Modifier.weight(if(canMirror) 1.4f else 1f).heightIn(min=64.dp).clip(RoundedCornerShape(15.dp))
        .background(accent.copy(alpha=if(enabled) .16f else .07f)).then(seatTarget).padding(10.dp),contentAlignment=Alignment.Center) {
        Text(action,fontSize=19.sp,fontWeight=FontWeight.Medium,color=if(enabled) accent else Muted)
      }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
      .clickable(enabled=enabled,role=Role.Button,onClickLabel="Driver setup for ${preset.name}",onClick=driver)
      .heightIn(min=60.dp).padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically,
      horizontalArrangement=Arrangement.spacedBy(10.dp)) {
      Text("Driver setup",fontSize=17.sp,fontWeight=FontWeight.Medium,color=Silver)
      Text(preset.cabin.summary(),modifier=Modifier.weight(1f),fontSize=15.sp,color=Muted,
        textAlign=androidx.compose.ui.text.style.TextAlign.End,maxLines=1,overflow=TextOverflow.Ellipsis)
      Text("›",fontSize=26.sp,color=accent)
    }
    Spacer(Modifier.height(6.dp))
  }
}
