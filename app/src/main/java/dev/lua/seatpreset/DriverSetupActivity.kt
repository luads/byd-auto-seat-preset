package dev.lua.seatpreset

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import android.widget.Toast

/** Non-exported. Editing is local. Only the explicit Apply button can change the car here. */
class DriverSetupActivity:ComponentActivity() {
  private val session by lazy { CabinSession(this) }
  private var editorState:Pair<Preset,CabinProfile>?=null
  @Suppress("DEPRECATION")
  override fun onRetainCustomNonConfigurationInstance():Any?=editorState
  private var busy by mutableStateOf(false)
  private var message by mutableStateOf("")
  override fun onWindowFocusChanged(hasFocus:Boolean) {
    super.onWindowFocusChanged(hasFocus)
    if(!hasFocus && busy) interruptRequest()
  }
  private fun interruptRequest() {
    session.cancel()
    if(busy) message="Interrupted. Check the car before trying again."
    busy=false
  }
  override fun onPause() {
    interruptRequest()
    super.onPause()
  }
  override fun onCreate(savedInstanceState:Bundle?) {
    super.onCreate(savedInstanceState)
    val store=PresetStore(this)
    val preset=runCatching {
      check(store.storageMessage()==null)
      store.all().single { it.id==intent.getStringExtra("id") }
    }.getOrElse { finish();return }
    setContent {
      var saved by remember { mutableStateOf(preset) }
      // Retain an editor draft across a display rotation only. Never save pending Apply.
      var draft by remember { mutableStateOf(
        (lastCustomNonConfigurationInstance as? Pair<*,*>)?.takeIf { it.first==preset }
          ?.let { it.second as? CabinProfile } ?: preset.cabin
      ) }
      SideEffect { editorState=saved to draft }
      var phones by remember { mutableStateOf<List<PhoneChoice>?>(null) }
      fun request(job:CabinSession.Job) {
        if(busy) return
        busy=true
        message=if(job==CabinSession.Job.APPLY) "Applying…" else "Reading…"
        session.run(saved,job) { result ->
          busy=false
          message=result.message
          if(result.display.isNotEmpty()) draft=draft.copy(display=draft.display+result.display)
          phones=result.phones
          if(result.launch!=null) Toast.makeText(this,message,Toast.LENGTH_LONG).show()
        }
      }
      DriverSetupScreen(saved,draft,phones,message,busy,
        change={ draft=it;message="" },back={ finish() },request=::request,save={
          runCatching {
            check(!Vehicle.moving() && store.storageMessage()==null)
            val list=store.all()
            check(saved in list)
            val next=saved.copy(cabin=draft)
            store.save(list.map { if(it==saved) next else it })
            saved=next
            message="Saved for ${saved.name}."
          }.onFailure { message="Could not save. Reopen this driver and try again." }
        })
    }
  }
}
