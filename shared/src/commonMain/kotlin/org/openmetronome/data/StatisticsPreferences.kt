package org.openmetronome.data

data class StatisticsPreferences(val minimumSessionSeconds: Int = 20, val activeDayMinutes: Int = 5) {
    init { require(minimumSessionSeconds in 0..3600); require(activeDayMinutes in 0..1440) }
}
