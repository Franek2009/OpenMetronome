package org.openmetronome.data

import org.junit.Assert.*
import org.junit.Test
import org.openmetronome.domain.model.*

class ConfigCodecTest {
    @Test fun `legacy vibration flag is ignored without changing visual pulse or tempo`() {
        val expected = MetronomeConfig(tempo = Tempo(91), visualPulse = false)
        val payload = ConfigCodec.encode(expected)
        assertFalse(payload.contains("vibration="))
        for (flag in listOf(true, false)) {
            assertEquals(expected, ConfigCodec.decode("$payload\nvibration=$flag"))
        }
    }

    @Test fun `version one legacy sound IDs and volume remain readable without migration`() {
        for (sound in ClickSound.standard) {
            val payload = "version=1\nvolumePercent=73\nclickSound=${sound.name}"
            assertEquals(SoundConfig(73, sound), ConfigCodec.decode(payload).sound)
        }
        assertEquals(46, ClickSound.entries.size)
    }

    @Test fun `old payloads retain classic full volume and extended fields round trip`() {
        val old = "version=1\nbpm=87\nmeter=SIX_EIGHT\nprobability=51"
        val restored = ConfigCodec.decode(old)
        assertEquals(SoundConfig(clickSound = ClickSound.CLASSIC), restored.sound)
        assertEquals(87, restored.tempo.bpm)
        for (sound in ClickSound.entries) for (percent in listOf(0, 37, 100)) {
            val config = restored.copy(sound = SoundConfig(percent, sound))
            assertEquals(config, ConfigCodec.decode(ConfigCodec.encode(config)))
        }
    }
    @Test fun `invalid sound values fail instead of silently replacing stored configuration`() {
        for (field in listOf("volumePercent=-1", "volumePercent=101", "volumePercent=NaN", "clickSound=UNKNOWN")) {
            assertThrows(IllegalArgumentException::class.java) { ConfigCodec.decode("version=1\n$field") }
        }
    }
    @Test fun `all settings survive a versioned round trip`() {
        val config = MetronomeConfig(Tempo(299), TimeSignature.SIX_EIGHT, false,
            SilenceConfig(51, true, 3, 4), false, SilenceProgression(true, 7, 13),
            TempoRamp(true, 290, 20, 17, 3), RhythmConfig(Subdivision.TRIPLETS, ClickAccent.entries))
        assertEquals(config, ConfigCodec.decode(ConfigCodec.encode(config)))
        assertEquals(MetronomeConfig(), ConfigCodec.decode(ConfigCodec.encode(MetronomeConfig())))
    }
    @Test fun `unknown version invalid enum boolean and ranges are rejected`() {
        for (payload in listOf("version=2", "version=1\nbpm=301", "version=1\naccent=yes", "version=1\nmeter=BAD", "version=1\naccents=MUTE,MUTE")) {
            assertThrows(IllegalArgumentException::class.java) { ConfigCodec.decode(payload) }
        }
        assertEquals(MetronomeConfig(sound = SoundConfig(clickSound = ClickSound.CLASSIC)), ConfigCodec.decode("version=1"))
    }
}
