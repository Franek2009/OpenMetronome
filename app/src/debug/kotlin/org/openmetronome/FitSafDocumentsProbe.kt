package org.openmetronome

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.Closeable
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Enabled only by instrumentation. Every pipe represents one synthetic SAF document. */
internal class FitSafDocumentsProbe : Closeable {
    private val blocked = ParcelFileDescriptor.createPipe()
    private val late = ParcelFileDescriptor.createPipe()
    private val replacement = ParcelFileDescriptor.createPipe()
    val documents = listOf("01-failure.fit", "02-blocked.fit", "03-late.fit", "04-replacement.fit")
    val blockedOpened = CountDownLatch(1)
    val lateOpening = CountDownLatch(1)
    val allowLateOpenReturn = CountDownLatch(1)
    val lateReturning = CountDownLatch(1)
    val replacementOpened = CountDownLatch(1)

    fun open(id: String, mode: String): ParcelFileDescriptor {
        require(mode == "r")
        return when (id) {
            documents[0] -> throw FileNotFoundException("Synthetic SAF opening failure")
            documents[1] -> blocked[0].also { blockedOpened.countDown() }
            documents[2] -> {
                lateOpening.countDown()
                check(allowLateOpenReturn.await(30, TimeUnit.SECONDS))
                late[0].also { lateReturning.countDown() }
            }
            documents[3] -> replacement[0].also { replacementOpened.countDown() }
            else -> error("Unknown synthetic document")
        }
    }

    fun blockedDescriptorClosed() = !blocked[0].fileDescriptor.valid()
    fun lateReaderClosed(timeoutMs: Int) = readerClosed(late[1], timeoutMs)
    fun replacementDescriptorClosed() = !replacement[0].fileDescriptor.valid()

    private fun readerClosed(writer: ParcelFileDescriptor, timeoutMs: Int): Boolean {
        val state = StructPollfd().apply {
            fd = writer.fileDescriptor
            // A pipe writer sees POLLERR when no read descriptor remains.
            events = 0
        }
        return Os.poll(arrayOf(state), timeoutMs) == 1 && state.revents.toInt() and OsConstants.POLLERR != 0
    }

    override fun close() {
        allowLateOpenReturn.countDown()
        (blocked + late + replacement).forEach { runCatching { it.close() } }
    }
}
