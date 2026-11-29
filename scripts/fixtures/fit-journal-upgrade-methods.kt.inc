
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
                same(expected, requireNotNull(request(fixture).getByteArray("archive")))
                assertEquals(6, schemaVersion(directory))
                assertFalse(File(directory, "restore-journal/active").exists())
                same(expected, requireNotNull(request(fixture).getByteArray("archive")))
                results.add("Room 5 → 6 journal v$version committed=$committed PASS")
            } finally {
                directory.deleteRecursively()
            }
        }
        File(context.cacheDir, "fit-b2-journal-results.txt").writeText(results.joinToString("\n", postfix = "\n"))
        index.deleteRecursively()
    }

    private fun schemaVersion(directory: File): Int =
        android.database.sqlite.SQLiteDatabase.openDatabase(File(directory, "practice.db").path, null,
            android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { it.version }
