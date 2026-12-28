package org.openmetronome.domain.audio

import kotlin.test.*

class SampleImportTest {
    @Test fun canonicalWavUsesLittleEndianAndPreservesSignedPcm() {
        val pcm = ShortArray(96).apply { this[1] = -258; this[2] = 258 }
        val wav = SamplePcm.encodeCanonical(pcm)
        assertContentEquals(byteArrayOf(-2, -2, 2, 1), wav.copyOfRange(46, 50))
        assertContentEquals(pcm, SamplePcm.decodeCanonical(wav))
        val prepared = SamplePcm.prepare(SamplePcm.decodeWav(wav))
        assertFalse(prepared.trimmed)
        assertContentEquals(prepared.pcm, SamplePcm.decodeCanonical(SamplePcm.encodeCanonical(prepared.pcm)))
    }

    @Test fun rejectTruncatedOversizedAndInvalidInput() {
        val wav = SamplePcm.encodeCanonical(ShortArray(48))
        assertFails { SamplePcm.decodeCanonical(wav) }
        assertFails { SamplePcm.decodeWav(wav.copyOf(wav.size - 1)) }
        assertFails { SamplePcm.decodeWav(wav.copyOf().apply { this[22] = 3 }) }
        assertFails { SamplePcm.decodeWav(wav.copyOf().apply { this[43] = -1 }) }
        assertFails { SamplePcm.decodeWav(wav.copyOf(SamplePcm.MAX_BYTES + 1)) }
        for (samples in listOf(DoubleArray(80001), DoubleArray(100) { .5 }, doubleArrayOf(1.0, -1.0),
                DoubleArray(96) { if (it == 2) Double.NaN else .1 })) {
            assertFails { SamplePcm.prepare(SamplePcm.Audio(8000, samples)) }
        }
    }
}
