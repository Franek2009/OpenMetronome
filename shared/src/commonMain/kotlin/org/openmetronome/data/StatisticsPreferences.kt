package org.openmetronome.data

data class StatisticsPreferences(val minimumSessionSeconds: Int = 20, val activeDayMinutes: Int = 5) {
    init { require(minimumSessionSeconds in 0..3600); require(activeDayMinutes in 0..1440) }
}

data class JournalPreferences(
    val practice: StatisticsPreferences = StatisticsPreferences(),
    val musicZone: String? = null,
    val musicDayMinutes: Int = 5,
    val weeklyGoalDays: Int? = null,
) {
    init {
        musicZone?.let(::requireJournalZone)
        require(musicDayMinutes in 0..1440 && (weeklyGoalDays == null || weeklyGoalDays in 1..7))
    }
}
