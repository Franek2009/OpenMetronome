package org.openmetronome.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.openmetronome.R
import org.openmetronome.domain.model.ClickSound
import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.data.CustomSampleItem

@Composable
fun SoundControls(config: MetronomeConfig, onChange: (MetronomeConfig) -> Unit, modifier: Modifier = Modifier,
    customSamples: List<CustomSampleItem> = emptyList()) {
    SoundPicker(config, onChange, customSamples, { stringResource(it.labelResource()) }, modifier,
        title = stringResource(R.string.sound_title),
        volume = stringResource(R.string.app_volume, config.sound.volumePercent),
        volumeDescription = stringResource(R.string.app_volume_slider),
        selected = { stringResource(R.string.selected_sound, it) },
        close = stringResource(R.string.sound_close))
}

internal fun ClickSound.labelResource(): Int = when (this) {
    ClickSound.SAMPLE_NATURAL -> R.string.sound_sample_natural
    ClickSound.SAMPLE_SHORT -> R.string.sound_sample_short
    ClickSound.SAMPLE_LOW -> R.string.sound_sample_low
    ClickSound.CLASSIC -> R.string.sound_classic
    ClickSound.WOOD -> R.string.sound_wood
    ClickSound.SHORT -> R.string.sound_short
    ClickSound.WOODBLOCK -> R.string.sound_woodblock
    ClickSound.RIMSHOT -> R.string.sound_rimshot
    ClickSound.COWBELL -> R.string.sound_cowbell
    ClickSound.CLAP -> R.string.sound_clap
    ClickSound.PULSE -> R.string.sound_pulse
    ClickSound.ELECTRO_LOW -> R.string.sound_electro_low
    ClickSound.ELECTRO_MID -> R.string.sound_electro_mid
    ClickSound.ELECTRO_HIGH -> R.string.sound_electro_high
    ClickSound.ELECTRO_DUAL -> R.string.sound_electro_dual
    ClickSound.IMPULSE_SHORT -> R.string.sound_impulse_short
    ClickSound.IMPULSE_FULL -> R.string.sound_curated_full
    ClickSound.IMPULSE_BRIGHT -> R.string.sound_impulse_bright
    ClickSound.IMPULSE_ROUGH -> R.string.sound_impulse_rough
    ClickSound.WOOD_DRY -> R.string.sound_wood_dry
    ClickSound.CLAVES -> R.string.sound_claves
    ClickSound.WOOD_RESONANT -> R.string.sound_wood_resonant
    ClickSound.WOOD_HARD -> R.string.sound_wood_hard
    ClickSound.METAL_BELL -> R.string.sound_metal_bell
    ClickSound.METAL_ANVIL -> R.string.sound_metal_anvil
    ClickSound.METAL_PING -> R.string.sound_metal_ping
    ClickSound.METAL_DRY -> R.string.sound_metal_dry
    ClickSound.NOISE_CRACK -> R.string.sound_noise_crack
    ClickSound.NOISE_BRUSH -> R.string.sound_noise_brush
    ClickSound.NOISE_RIM -> R.string.sound_noise_rim
    ClickSound.NOISE_WIDE -> R.string.sound_noise_wide
    ClickSound.FULL_LOW_750 -> R.string.sound_curated_low
    ClickSound.FULL_LOW_900 -> R.string.sound_full_low_900
    ClickSound.FULL_HIGH_1200 -> R.string.sound_curated_bright
    ClickSound.FULL_HIGH_1400 -> R.string.sound_full_high_1400
    ClickSound.FULL_HIGH_1650 -> R.string.sound_curated_high
    ClickSound.FULL_SHORT -> R.string.sound_curated_short
    ClickSound.FULL_TIGHT -> R.string.sound_full_tight
    ClickSound.FULL_LONG -> R.string.sound_full_long
    ClickSound.FULL_HELD -> R.string.sound_curated_long
    ClickSound.FULL_SOFT -> R.string.sound_full_soft
    ClickSound.FULL_BRIGHT -> R.string.sound_full_bright
    ClickSound.FULL_ROUND -> R.string.sound_full_round
    ClickSound.FULL_DENSE -> R.string.sound_full_dense
    ClickSound.FULL_LOW_DENSE -> R.string.sound_full_low_dense
    ClickSound.FULL_HIGH_TIGHT -> R.string.sound_full_high_tight
}
