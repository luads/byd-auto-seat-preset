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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class HomeState(val presets:List<Preset>, val status:String, val result:String, val demoTools:Boolean)

@Composable
internal fun PresetScreen(state:HomeState, settings:()->Unit, add:()->Unit, demo:()->Unit,
    edit:(Preset)->Unit, save:(Preset)->Unit, load:(Preset,Set<String>?)->Unit) {
  var mirror by remember { mutableStateOf<Preset?>(null) }
  val progress=Vehicle.progress.value
  val busy=progress!=null
  MaterialTheme(colorScheme=darkColorScheme(background=Canvas,surface=Card,onSurface=Silver,primary=Blue)) {
    Surface(color=Canvas,contentColor=Silver,modifier=Modifier.fillMaxSize()) {
      BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
        val wide=maxWidth>=780.dp
        val imageHeight=(maxHeight*.26f).coerceIn(100.dp,224.dp)
        Column(Modifier.widthIn(max=1280.dp).fillMaxSize().padding(horizontal=if(wide) 32.dp else 18.dp)) {
          Row(Modifier.fillMaxWidth().heightIn(min=100.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
              Text("Seat Presets",fontSize=28.sp,fontWeight=FontWeight.Medium)
              Text(progress ?: state.status,color=if(busy) Blue else Muted,fontSize=16.sp)
            }
            if(busy) {
              Button(onClick={ Vehicle.cancel() },colors=ButtonDefaults.buttonColors(containerColor=Color(0xffffb4a9),contentColor=Canvas),
                shape=RoundedCornerShape(16.dp),modifier=Modifier.size(176.dp,68.dp)) { Text("Stop",fontSize=22.sp) }
            } else TonalAction("Settings",onClick=settings)
          }
          if(busy) LinearProgressIndicator(Modifier.fillMaxWidth(),color=Blue,trackColor=Raised)
          Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical=12.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            state.presets.chunked(if(wide) 2 else 1).forEachIndexed { row,items ->
              Row(horizontalArrangement=Arrangement.spacedBy(18.dp)) {
                items.forEachIndexed { col,preset ->
                  val slot=row*(if(wide) 2 else 1)+col
                  val saved=preset.position!=null
                  val accent=if(slot==1) Color(0xff88cabb) else Blue
                  val canMirror=!BuildConfig.DEMO && preset.position?.let { PositionFeedback.accepts(it) && it.coordinates.keys.containsAll(MirrorTrialCommand.axes) }==true
                  val shape=RoundedCornerShape(26.dp)
                  Column(Modifier.weight(1f).clip(shape).background(Brush.linearGradient(listOf(Card,Color(0xff1b2026))))
                    .border(1.dp,Border,shape).combinedClickable(enabled=!busy,onLongClickLabel="Save current position",
                      onLongClick={save(preset)},onClickLabel=if(saved) "Load seat" else "Save position",
                      onClick={if(saved) load(preset,null) else save(preset)}).padding(22.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                      Text("%02d".format(slot+1),color=accent,fontWeight=FontWeight.Medium,fontSize=19.sp,
                        modifier=Modifier.clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha=.12f)).padding(14.dp))
                      Column(Modifier.weight(1f).padding(horizontal=16.dp)) {
                        Text(preset.name,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=28.sp,fontWeight=FontWeight.Medium)
                        Text(if(!saved) "No position saved" else if(canMirror) "Seat and mirrors saved" else "Seat saved",color=Muted,fontSize=15.sp)
                      }
                      TextButton(enabled=!busy,onClick={edit(preset)},modifier=Modifier.heightIn(min=56.dp)) { Text("Edit",color=Muted,fontSize=17.sp) }
                    }
                    if(slot<2) Image(painterResource(R.drawable.seat_matte),null,Modifier.fillMaxWidth().height(imageHeight).padding(6.dp))
                    else Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                      if(canMirror) TonalAction("Mirrors",Modifier.weight(1f),!busy) { mirror=preset }
                      Box(Modifier.weight(1f).heightIn(min=64.dp).clip(RoundedCornerShape(16.dp)).background(accent.copy(alpha=.13f)),contentAlignment=Alignment.Center) {
                        Text(if(saved) "Load seat  →" else "Save position",fontSize=19.sp,fontWeight=FontWeight.Medium,color=accent)
                      }
                    }
                  }
                }
                if(wide && items.size==1) Spacer(Modifier.weight(1f))
              }
            }
            if(state.result.isNotBlank()) Text(state.result,color=Silver,fontSize=17.sp,modifier=Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(16.dp))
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
      AlertDialog(onDismissRequest={mirror=null},title={Text("Load for ${preset.name}?")},
        text={Text("Both mirrors will tilt to their saved positions. Stay in P with the parking brake applied. Keep the physical controls ready and check the view before driving.")},
        confirmButton={
          Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            TonalAction("Seat and mirrors",Modifier.fillMaxWidth(),!busy) { mirror=null;load(preset,PositionFeedback.properties.keys) }
            TonalAction("Mirrors only",Modifier.fillMaxWidth(),!busy) { mirror=null;load(preset,MirrorTrialCommand.axes.toSet()) }
          }
        },dismissButton={TextButton(onClick={mirror=null},modifier=Modifier.heightIn(min=56.dp)) { Text("Cancel") }})
    }
  }
}
