package org.openmetronome.data

import java.time.ZoneId

data class AppPreferences(val display: PracticeDisplayPreferences = PracticeDisplayPreferences(),
    val statistics: StatisticsPreferences = StatisticsPreferences(),
    val musicStatistics: MusicStatisticsPreferences? = null,
    val groupingGap: PracticeGroupingGap? = null)

object AppPreferencesCodec {
    fun encode(value: AppPreferences): String = with(value) {
        BackupPreferencesCodec.encode(BackupPreferences(display, statistics, musicStatistics?.let {
            BackupMusicPreferences(it.zone.id, it.activeDayMinutes, it.weeklyGoalDays)
        }, groupingGap))
    }

    fun decode(value: String): AppPreferences = with(BackupPreferencesCodec.decode(value)) {
        AppPreferences(display, statistics, musicStatistics?.let {
            MusicStatisticsPreferences(ZoneId.of(it.zone), it.activeDayMinutes, it.weeklyGoalDays)
        }, groupingGap)
    }

    internal fun forRestore(incoming: String?, previous: String?): String? {
        if (incoming == null) return previous
        val settings = decode(incoming)
        val current = previous?.let(::decode) ?: return incoming
        val resolved = settings.copy(musicStatistics = settings.musicStatistics ?: current.musicStatistics,
            groupingGap = settings.groupingGap ?: current.groupingGap)
        return if (resolved == settings) incoming else encode(resolved)
    }

    internal fun forCompatibility(payload: String?): String? = payload?.let { value ->
        val settings = decode(value)
        if (settings.musicStatistics == null && settings.groupingGap == null) value
        else encode(settings.copy(musicStatistics = null, groupingGap = null))
    }
}
