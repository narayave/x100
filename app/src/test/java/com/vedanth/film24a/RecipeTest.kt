package com.vedanth.film24a

import org.junit.Assert.assertEquals
import org.junit.Test

class RecipeTest {
    // Every dial position must map to a recipe and back to the same position, or the Q menu jumps around.
    @Test
    fun everySettingValueRoundTrips() {
        val r = PRESETS.first()
        for (s in settings(listOf(CC, CN))) for (i in s.values.indices) {
            assertEquals("${s.label} #$i (${s.values[i]})", i, s.get(s.set(r, i)))
        }
    }

    @Test
    fun presetsShowFujiValues() {
        val portra = PRESETS.first { it.name == "Kodak Portra 400 v2" }
        val shown = settings(listOf(CC, CN)).associate { it.label to it.values[it.get(portra)] }
        assertEquals("5200K", shown["White balance"])
        assertEquals("R+1  B−6", shown[WB_SHIFT])
        assertEquals("−2", shown["Shadow"])
        assertEquals("Strong, small", shown["Grain"])
    }

    @Test
    fun kelvinAboveDaylightWarms() {
        val warm = PRESETS.first().copy(wb = 8000, wbR = 0, wbB = 0).look(null).wb
        val cool = PRESETS.first().copy(wb = 3200, wbR = 0, wbB = 0).look(null).wb
        assert(warm[0] > warm[2]) { "8000K should push red over blue: ${warm.toList()}" }
        assert(cool[2] > cool[0]) { "3200K should push blue over red: ${cool.toList()}" }
    }

    // Photos and videos share this crop; video encoders reject odd sizes.
    @Test
    fun crop32KeepsOrientationAndEvenSizes() {
        org.junit.Assert.assertEquals(4000 to 2666, crop32(4000, 3000))   // 4:3 photo
        org.junit.Assert.assertEquals(1920 to 2880, crop32(2160, 2880))   // portrait 4:3 clip
        org.junit.Assert.assertEquals(3240 to 2160, crop32(3840, 2160))   // 16:9 clip loses the sides
        org.junit.Assert.assertEquals(1080 to 720, crop32(1081, 721))     // odd input -> even output
    }
}
