package org.openmetronome.ui.theme

import org.junit.Assert.*
import org.junit.Test

class PalettesTest {
    @Test fun allBuiltinsHaveStableIdsAndReadableControls() {
        assertEquals(30, builtins.size)
        assertEquals(30, builtins.distinctBy { it.id }.size)
        for (p in builtins) {
            assertTrue(p.id.matches(Regex("[a-z0-9-]+")))
            assertEquals(4, p.colors.size)
            assertTrue(p.id, contrast(p.background, p.ink) >= 4.5)
            assertTrue(p.id, contrast(p.background, p.muted) >= 4.5)
            assertTrue(p.id, contrast(p.surface, p.ink) >= 4.5)
            for (marker in listOf(p.accent, p.pulse, p.line)) {
                assertTrue(p.id, contrast(p.background, marker) >= 3)
                assertTrue(p.id, contrast(marker, foreground(marker)) >= 4.5)
            }
        }
    }

    @Test fun textAndIndicatorsWorkOnBothSurfacesEvenAtTheBlackWhiteBoundary() {
        val values = listOf("#000000", "#FFFFFF", "#777777", "#757575", "#80FF80").map(::rgb)
        val custom = values.flatMap { bg -> values.flatMap { panel -> values.map { accent ->
            Palette("user-test", "Test", listOf(bg, panel, accent, panel))
        } } }
        for (p in builtins + custom) {
            for (surface in listOf(p.background, p.surface)) {
                for (text in listOf(p.ink, p.muted, p.primary, p.error))
                    assertTrue(p.toString(), contrast(surface, text) >= 4.5)
                for (indicator in listOf(p.pulse, p.accent, p.line))
                    assertTrue(p.toString(), contrast(surface, indicator) >= 3.0)
            }
            for (control in listOf(p.primary, p.error, p.accent, p.panel))
                assertTrue(contrast(control, foreground(control)) >= 4.5)
            assertTrue(contrast(p.accent, p.track) >= 3.0)
        }
    }

    @Test fun automaticSwitchAndRemovingACustomPaletteKeepIndependentSelections() {
        val own = Palette("user-example", "Próba", suggest(listOf(rgb("#88DD10")), 1, 0))
        val saved = Appearance(automatic = true, custom = listOf(own)).choose(own.id, false)
        val preview = saved.choose("studio", true)
        assertEquals(own, preview.current(false))
        assertEquals("studio", preview.current(true).id)
        assertEquals(DEFAULT_THEME, saved.current(true).id)
        assertEquals("ivory", preview.remove(own.id).current(false).id)
        assertEquals("studio", preview.remove(own.id).current(true).id)
        assertEquals(DEFAULT_THEME, preview.copy(automatic = false).current(false).id)
    }

    @Test fun mixingOfflineRespectsLimitsAndHasThreeVariants() {
        val seeds = listOf(rgb("#440088"), rgb("#FFAA00"), rgb("#EEFFEE"))
        for (n in 1..3) for (i in 0..14) {
            val result = (0..2).map { mode -> suggest(seeds.take(n), mode, i) }
            assertEquals(3, result.distinct().size)
            result.forEach { assertEquals(4, it.size) }
        }
        assertThrows(IllegalArgumentException::class.java) { suggest(emptyList(), 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { rgb("#00000Z") }
    }
}
