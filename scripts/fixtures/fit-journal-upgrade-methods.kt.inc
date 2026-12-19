
    @Test fun seedRoom5UpdateFixtures(): Unit = runBlocking {
        val base = journalUpgradeBase()
        val index = File(context.cacheDir, "fit-b2-journal-fixtures-$base")
        check(index.mkdir())
        val before = archive(91)
        val after = archive(137)
        for (version in journalVersions(base)) for (committed in listOf(false, true)) {
            val fixture = UUID.randomUUID().toString()
            val directory = File(context.cacheDir, "restore-probes/$fixture")
            if (version == 1) {
                request(fixture, if (committed) before else after)
                val journal = RestoreJournal(File(directory, "restore-journal"))
                journal.prepare(BackupArchive.read(before.inputStream()), BackupArchive.read(after.inputStream()))
                if (committed) journal.markCommitted()
            } else {
                request(fixture, before)
                request(fixture, after, if (committed) RestoreCheckpoint.COMMITTED else RestoreCheckpoint.DATABASE_COMMITTED)
            }
            assertEquals(base, schemaVersion(directory))
            assertTrue(File(directory, "restore-journal/active/ready").isFile)
            assertEquals(committed, File(directory, "restore-journal/active/committed").isFile)
            File(index, "$version-$committed").writeText(fixture)
            File(index, "$version-$committed.ombak").writeBytes(if (committed) after else before)
        }
    }

    @Test fun recoverAfterRoom7ApkUpdate(): Unit = runBlocking {
        val base = journalUpgradeBase()
        val index = File(context.cacheDir, "fit-b2-journal-fixtures-$base")
        val results = mutableListOf<String>()
        for (version in journalVersions(base)) for (committed in listOf(false, true)) {
            val fixture = File(index, "$version-$committed").readText()
            val directory = File(context.cacheDir, "restore-probes/$fixture")
            try {
                assertEquals(base, schemaVersion(directory))
                val expected = File(index, "$version-$committed.ombak").readBytes()
                val actual = requireNotNull(request(fixture).getByteArray("archive"))
                sameAcrossApkUpdate(expected, actual)
                if (base == 6) {
                    val id = BackupArchive.read(expected.inputStream()).musicActivities.single { it.deletedAt != null }.id
                    android.database.sqlite.SQLiteDatabase.openDatabase(File(directory, "practice.db").path, null,
                        android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
                        db.rawQuery("SELECT activityId,importKey,fingerprint,summaryReasonCode FROM fit_activity_origins", null).use {
                            assertTrue(it.moveToFirst())
                            assertEquals(id, it.getString(0))
                            assertEquals("fit-sha256:v1:${"a".repeat(64)}:0", it.getString(1))
                            assertEquals("b".repeat(64), it.getString(2))
                            assertTrue(it.isNull(3))
                            assertFalse(it.moveToNext())
                        }
                    }
                }
                assertEquals(7, schemaVersion(directory))
                assertFalse(File(directory, "restore-journal/active").exists())
                sameAcrossApkUpdate(expected, requireNotNull(request(fixture).getByteArray("archive")))
                results.add("Room $base → 7 journal v$version committed=$committed PASS")
            } finally {
                directory.deleteRecursively()
            }
        }
        File(context.cacheDir, "fit-b2-journal-results.txt").writeText(results.joinToString("\n", postfix = "\n"))
        index.deleteRecursively()
    }

    // This instrumentation APK links to the updated app after install -r. Use stable
    // getters because BackupSnapshot.copy changes its signature with the new FIT1 field.
    private fun sameAcrossApkUpdate(expected: ByteArray, actual: ByteArray) {
        val old = BackupArchive.read(expected.inputStream())
        val updated = BackupArchive.read(actual.inputStream())
        // Settings are re-encoded on restore. Only the retired 1.3.0 field may disappear.
        val expectedSettings = old.settings.lines()
            .filterNot { it == "vibration=false" || it == "vibration=true" }
            .joinToString("\n")
        assertEquals(expectedSettings, updated.settings)
        assertEquals(old.preferences, updated.preferences)
        assertEquals(old.presets, updated.presets)
        assertEquals(old.sessions, updated.sessions)
        assertEquals(old.days, updated.days)
        assertEquals(old.samples, updated.samples)
        assertEquals(old.musicActivities, updated.musicActivities)
        assertEquals(old.groupingCorrections, updated.groupingCorrections)
        assertEquals(old.sampleFiles.keys, updated.sampleFiles.keys)
        old.sampleFiles.forEach { (id, bytes) -> assertArrayEquals(bytes, updated.sampleFiles[id]) }
    }

    private fun journalUpgradeBase(): Int =
        requireNotNull(InstrumentationRegistry.getArguments().getString("journalUpgradeBase")).toInt()

    private fun journalVersions(base: Int): IntRange = when (base) {
        5 -> 1..2
        6 -> 3..3
        else -> error("Unexpected upgrade base")
    }

    private fun schemaVersion(directory: File): Int =
        android.database.sqlite.SQLiteDatabase.openDatabase(File(directory, "practice.db").path, null,
            android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { it.version }
