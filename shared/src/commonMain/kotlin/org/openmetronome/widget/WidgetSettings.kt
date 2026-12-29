package org.openmetronome.widget

import org.openmetronome.domain.model.MusicActivityKind

enum class WidgetStatisticsScope { METRONOME, MUSIC }

data class WidgetShortcut(val category: MusicActivityKind = MusicActivityKind.INDIVIDUAL_PRACTICE,
    val instrument: String = "", val durationMinutes: Int = 30) {
    init { require(durationMinutes in 1..10_080); require(instrument.length <= 120) }

    companion object {
        /** A platform intent may outlive the version that created it. Reject incompatible values. */
        fun fromIntent(category: String, instrument: String, minutes: Int): WidgetShortcut? = try {
            WidgetShortcut(MusicActivityKind.valueOf(category), instrument.trim(), minutes)
        } catch (_: IllegalArgumentException) { null }
    }
}

fun MusicActivityKind.widgetLabel(): String = when (this) {
    MusicActivityKind.LESSON -> "Lekcja"
    MusicActivityKind.INDIVIDUAL_PRACTICE -> "Ćwiczenie"
    MusicActivityKind.ENSEMBLE_REHEARSAL -> "Próba"
    MusicActivityKind.CONCERT -> "Koncert"
    MusicActivityKind.OTHER -> "Inne"
}

fun MusicActivityKind.compactWidgetLabel(): String = when (this) {
    MusicActivityKind.LESSON -> "Lek."
    MusicActivityKind.INDIVIDUAL_PRACTICE -> "Ćw."
    MusicActivityKind.ENSEMBLE_REHEARSAL -> "Pró."
    MusicActivityKind.CONCERT -> "Kon."
    MusicActivityKind.OTHER -> "Inne"
}

private val defaults = listOf(
    WidgetShortcut(MusicActivityKind.INDIVIDUAL_PRACTICE, durationMinutes = 30),
    WidgetShortcut(MusicActivityKind.LESSON, durationMinutes = 45),
    WidgetShortcut(MusicActivityKind.ENSEMBLE_REHEARSAL, durationMinutes = 60),
    WidgetShortcut(MusicActivityKind.OTHER, durationMinutes = 15),
)

data class WidgetConfiguration(
    val scope: WidgetStatisticsScope = WidgetStatisticsScope.METRONOME,
    val showStreak: Boolean = true,
    val showWeek: Boolean = true,
    val showActiveDays: Boolean = true,
    val showChart: Boolean = true,
    val category: MusicActivityKind = MusicActivityKind.INDIVIDUAL_PRACTICE,
    val instrument: String = "",
    val durationMinutes: Int = 30,
    val shortcuts: List<WidgetShortcut> = emptyList(),
) {
    init { require(durationMinutes in 1..10_080); require(instrument.length <= 120); require(shortcuts.size <= SLOT_COUNT) }

    fun template() = WidgetShortcut(category, instrument, durationMinutes)

    /** Old configurations may have fewer than four entries. Preserve the defaults by position. */
    fun shortcut(slot: Int): WidgetShortcut {
        require(slot in 0 until SLOT_COUNT)
        return shortcuts.getOrNull(slot) ?: defaults[slot]
    }

    companion object {
        const val SLOT_COUNT = 4
    }
}
