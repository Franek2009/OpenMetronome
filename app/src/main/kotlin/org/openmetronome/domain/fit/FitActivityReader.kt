package org.openmetronome.domain.fit

import java.io.IOException
import java.io.InputStream

internal object FitActivityReader {
    fun read(input: InputStream, budget: FitReadBudget = FitReadBudget(),
        checkCancelled: () -> Unit = {}): FitActivityFile =
        FitStreamReader.read(FitSource { buffer, length ->
            val count = input.read(buffer, 0, length)
            if (count == 0) throw IOException("FIT source made no progress")
            count
        }, budget, checkCancelled)
}
