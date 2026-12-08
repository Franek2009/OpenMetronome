package org.openmetronome

import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import androidx.annotation.RequiresApi
import org.junit.Assert.*
import org.junit.Test

class MetronomeVibrationTest {
    @Test fun mediaUsageStartsAtApi33() {
        assertFalse(supportsMediaVibration(26))
        assertFalse(supportsMediaVibration(32))
        assertTrue(supportsMediaVibration(33))
        assertTrue(supportsMediaVibration(35))
    }

    @Test fun dispatchesOneUnchangedPulseWithPlatformAppropriateUsage() {
        val expectedEffect = VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE)
        var legacyCalls = 0
        var mediaCalls = 0
        sendMetronomeVibration(
            legacy = { effect ->
                assertEquals(expectedEffect, effect)
                legacyCalls++
            },
            media = { effect, usage ->
                assertEquals(expectedEffect, effect)
                assertEquals(VibrationAttributes.USAGE_MEDIA, usage)
                mediaCalls++
            },
        )
        assertEquals(1, legacyCalls + mediaCalls)
        assertEquals(if (Build.VERSION.SDK_INT >= 33) 1 else 0, mediaCalls)
        if (Build.VERSION.SDK_INT >= 33) verifyMediaAttributes()
    }

    @RequiresApi(33)
    private fun verifyMediaAttributes() {
        val attributes = MetronomeMediaVibration.attributes(VibrationAttributes.USAGE_MEDIA)
        assertEquals(VibrationAttributes.USAGE_MEDIA, attributes.usage)
        assertEquals(0, attributes.flags)
    }
}
