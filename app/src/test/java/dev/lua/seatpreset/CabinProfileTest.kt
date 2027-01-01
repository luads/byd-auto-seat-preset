package dev.lua.seatpreset

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class CabinProfileTest {
  private val profile=CabinProfile(mapOf(DisplayField.HEIGHT to 1,DisplayField.LIGHT to 6,
    DisplayField.ANGLE to 11,DisplayField.NAV to 3),Projection.APPLE,"a".repeat(64),true)
  private val preset=Preset("one","Driver 1",Position(mapOf("demo-axis" to 50.0),"simulation","simulation-v1"),123L,profile)
  private val state=VehicleSnapshot(Gear.P,true,0.0,100L)
  private fun rejects(fn:()->Unit) { assertTrue(runCatching { fn() }.isFailure) }

  @Test fun portableBackupsKeepLevelsButDropDeviceAndApplyPermission() {
    val doc=PresetDocument(listOf(preset,Preset("two","Driver 2")),listOf("one","two"))
    assertEquals(doc,PresetCodec.decode(PresetCodec.encode(doc)))
    val exported=PresetCodec.encode(PresetCodec.portable(doc))
    assertFalse(exported.contains("pairedKey"))
    val decoded=PresetCodec.decode(exported)
    assertEquals(profile.copy(pairedKey=null,afterSeat=false),decoded.presets.first().cabin)
    assertEquals(preset.position,decoded.presets.first().position)
    assertEquals(CabinProfile(),decoded.presets.last().cabin)
  }

  @Test fun oldFilesNeverEnableDriverSetup() {
    val original=PresetCodec.defaults()
    assertEquals(original,PresetCodec.decode(PresetCodec.encode(original)))
    assertFalse(PresetCodec.encode(original).contains("cabin"))
    assertFalse(CabinProfile().configured())
    rejects { CabinProfile(afterSeat=true) }
  }

  @Test fun rejectUntrustedOrMalformedValues() {
    for(field in DisplayField.values()) for(v in listOf(0,-1,field.range.last+1,1.3,"1",JSONObject.NULL)) {
      rejects { CabinProfile.decode(profile.encode().put(field.name,v)) }
    }
    for((key,value) in listOf("projection" to "com.untrusted.app","pairedKey" to "address",
        "afterSeat" to "true","command" to "other")) rejects { CabinProfile.decode(profile.encode().put(key,value)) }
  }
  @Test fun displayScale() {
    assertEquals("-10",DisplayField.HEIGHT.format(1))
    assertEquals("0",DisplayField.HEIGHT.format(11))
    assertEquals("+10",DisplayField.HEIGHT.format(21))
    assertEquals("-2.0°",DisplayField.ANGLE.format(1))
    assertEquals("0.4°",DisplayField.ANGLE.format(7))
    assertEquals("Full",DisplayField.NAV.format(4))
  }
  @Test fun onlyForegroundSuccessfulOptedInCardCanFollow() {
    for(origin in RecallOrigin.values()) {
      assertEquals(origin==RecallOrigin.CARD,CabinPolicy.follow(preset,true,origin,true))
      assertFalse(CabinPolicy.follow(preset,false,origin,true))
      assertFalse(CabinPolicy.follow(preset,true,origin,false))
      assertFalse(CabinPolicy.follow(preset.copy(cabin=profile.copy(afterSeat=false)),true,origin,true))
      assertFalse(CabinPolicy.follow(preset.copy(position=null),true,origin,true))
    }
  }

  @Test fun blockStaleUnparkedCancelledUnknownOrExpired() {
    CabinPolicy.guard(100L,150L,state,true)
    for(v in listOf(state.copy(gear=null),state.copy(gear=Gear.D),state.copy(parkingBrake=null),
      state.copy(parkingBrake=false),state.copy(speedKph=1.0),state.copy(sampledAtMs=null),
      state.copy(sampledAtMs=400L))) rejects { CabinPolicy.guard(100L,150L,v,true) }
    rejects { CabinPolicy.guard(100L,3000L,state,true) }
    rejects { CabinPolicy.guard(100L,10500L,state.copy(sampledAtMs=10450),true) }
    rejects { CabinPolicy.guard(100L,150L,state,false) }
  }
  @Test fun missingOrIdenticalReadingsNeverWriteAndFailedWriteIsNotRepeated() {
    val attempts=mutableListOf<DisplayField>()
    val failures=CabinPolicy.apply(profile.display,{},{
      when(it) { DisplayField.HEIGHT->0;DisplayField.LIGHT->6;DisplayField.ANGLE->null;DisplayField.NAV->2 }
    },{ field,_->attempts+=field;error("lost") },{},{})
    assertEquals(listOf(DisplayField.NAV),attempts)
    assertEquals(3,failures.size)
  }
  @Test fun readbackIsRequiredAndCancellationBetweenReadAndWriteStopsWork() {
    var count=0
    val field=DisplayField.HEIGHT
    val mismatch=CabinPolicy.apply(mapOf(field to 12),{},{11},{_,_->count++},{},{})
    assertEquals(listOf(field.label),mismatch)
    assertEquals(1,count)
    var checks=0
    rejects { CabinPolicy.apply(mapOf(field to 12),{ check(++checks==1) },{11},{_,_->count++},{},{}) }
    assertEquals(1,count)
  }
}
