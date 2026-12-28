package org.openmetronome.data

data class BackupMusicPreferences(val zone: String, val activeDayMinutes: Int, val weeklyGoalDays: Int?) {
    init {
        requireJournalZone(zone)
        require(activeDayMinutes in 0..1440 && (weeklyGoalDays == null || weeklyGoalDays in 1..7))
    }
}

data class BackupPreferences(val display: PracticeDisplayPreferences = PracticeDisplayPreferences(),
    val statistics: StatisticsPreferences = StatisticsPreferences(),
    val musicStatistics: BackupMusicPreferences? = null,
    val groupingGap: PracticeGroupingGap? = null)

object BackupPreferencesCodec {
    fun encode(value: BackupPreferences): String = with(value) {
        buildString {
            append("version=1\nawake=${display.keepFullscreenAwake}\nreduceMotion=${display.reduceMotion}\nminimumSessionSeconds=${statistics.minimumSessionSeconds}\nactiveDayMinutes=${statistics.activeDayMinutes}")
            musicStatistics?.let {
                append("\nmusicZone=${it.zone}\nmusicActiveDayMinutes=${it.activeDayMinutes}\nmusicWeeklyGoalDays=${it.weeklyGoalDays ?: 0}")
            }
            groupingGap?.let { append("\npracticeGroupingGap=${it.name}") }
        }
    }
    fun decode(value: String): BackupPreferences {
        require(value.length <= 4096)
        val fields = value.lineSequence().filter { it.isNotBlank() }.associate {
            val parts = it.split('=', limit = 2); require(parts.size == 2); parts[0] to parts[1]
        }
        require(fields["version"] == "1")
        val music = fields["musicZone"]?.let { zone ->
            BackupMusicPreferences(zone, fields["musicActiveDayMinutes"]?.toInt() ?: 5,
                fields["musicWeeklyGoalDays"]?.toInt()?.takeUnless { it == 0 })
        }
        require(music != null || ("musicActiveDayMinutes" !in fields && "musicWeeklyGoalDays" !in fields))
        return BackupPreferences(PracticeDisplayPreferences(fields["awake"]?.toBooleanStrict() ?: false,
            fields["reduceMotion"]?.toBooleanStrict() ?: false), StatisticsPreferences(
            fields["minimumSessionSeconds"]?.toInt() ?: 20, fields["activeDayMinutes"]?.toInt() ?: 5), music,
            fields["practiceGroupingGap"]?.let(PracticeGroupingGap::valueOf))
    }
}
