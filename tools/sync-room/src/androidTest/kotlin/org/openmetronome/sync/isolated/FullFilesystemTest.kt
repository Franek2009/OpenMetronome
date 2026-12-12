package org.openmetronome.sync.isolated

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FullFilesystemTest {
    @Test fun kernelSpaceExhaustionRollsBackRoomAndAllowsExactRetry() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val argument = requireNotNull(InstrumentationRegistry.getArguments().getString("scratch"))
        val scratch = File(context.cacheDir,"room-full").canonicalFile
        require(File(argument).canonicalFile == scratch && scratch.isDirectory)
        val stats = Os.statvfs(scratch.path)
        val size = stats.f_blocks * stats.f_frsize
        // Never fill app storage or an entire emulator userdata volume.
        require(size in 1_000_000L..8_500_000L &&
            Os.stat(scratch.path).st_dev != Os.stat(context.cacheDir.path).st_dev)
        val filler = File(scratch,"controlled-filler")
        check(!filler.exists())
        val alpha = File(context.cacheDir,"enospc-source-fixture.sqlite")
        Harness(alpha,File(scratch,"beta.sqlite")).use { h ->
            h.configure()
            h.a.save(record,preset("Before full",83))
            h.transfer()
            h.a.save(record,preset("Committed later",84),h.a.project(record).revision)
            h.begin()
            val finish = h.pages()
            h.b.db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use {
                check(it.moveToFirst() && it.getInt(0) == 0)
            }
            try {
                val fd = Os.open(filler.path,OsConstants.O_CREAT or OsConstants.O_EXCL or OsConstants.O_WRONLY,384)
                try {
                    val block = ByteArray(4096)
                    val err = assertThrows(ErrnoException::class.java) {
                        repeat((size / block.size).toInt()+3) { Os.write(fd,block,0,block.size) }
                    }
                    assertEquals(OsConstants.ENOSPC,err.errno)
                } finally {
                    Os.close(fd)
                }
                val failure = assertThrows(SQLiteException::class.java) {
                    h.receiver.accept(id(1),finish)
                }
                InstrumentationRegistry.getInstrumentation().sendStatus(2,Bundle().apply {
                    putString("enospc","kernel_errno=${OsConstants.ENOSPC} room_error=${failure.javaClass.simpleName} filesystem_bytes=$size")
                })
            } finally {
                check(!filler.exists() || filler.delete())
            }
            h.reopen()
            assertEquals("Before full",h.b.project(record).values.single().name)
            assertEquals(1L,h.b.dao.cursor("in",routeBA.binding(1,1))?.size)
            h.sender.accept(id(2),requireNotNull(h.receiver.accept(id(1),finish)))
            assertEquals("Committed later",h.b.project(record).values.single().name)
            assertEquals(2L,h.b.dao.cursor("in",routeBA.binding(1,1))?.size)
        }
    }
}
