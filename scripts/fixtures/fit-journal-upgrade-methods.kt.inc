
    @Test fun seedRoom5UpdateFixtures(): Unit = runBlocking {
        val index = File(context.cacheDir, "fit-b2-journal-fixtures")
        check(index.mkdir())
        val before = archive(91)
        val after = archive(137)
        for (version in 1..2) for (committed in listOf(false, true)) {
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
            assertEquals(5, schemaVersion(directory))
            assertTrue(File(directory, "restore-journal/active/ready").isFile)
            assertEquals(committed, File(directory, "restore-journal/active/committed").isFile)
            File(index, "$version-$committed").writeText(fixture)
            File(index, "$version-$committed.ombak").writeBytes(if (committed) after else before)
        }
    }

    @Test fun recoverAfterRoom6ApkUpdate(): Unit = runBlocking {
        val index = File(context.cacheDir, "fit-b2-journal-fixtures")
        val results = mutableListOf<String>()
        for (version in 1..2) for (committed in listOf(false, true)) {
            val fixture = File(index, "$version-$committed").readText()
            val directory = File(context.cacheDir, "restore-probes/$fixture")
            try {
                assertEquals(5, schemaVersion(directory))
                val expected = File(index, "$version-$committed.ombak").readBytes()
                sameAcrossApkUpdate(expected, requireNotNull(request(fixture).getByteArray("archive")))
                assertEquals(6, schemaVersion(directory))
                assertFalse(File(directory, "restore-journal/active").exists())
                sameAcrossApkUpdate(expected, requireNotNull(request(fixture).getByteArray("archive")))
                results.add("Room 5 → 6 journal v$version committed=$committed PASS")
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
        assertEquals(old.settings, updated.settings)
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

    private fun schemaVersion(directory: File): Int =
        android.database.sqlite.SQLiteDatabase.openDatabase(File(directory, "practice.db").path, null,
            android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { it.version }
