package org.openmetronome.sync.isolated

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class ReferenceVectorTest {
    @Test fun eightReferenceHistoriesWithReorderedDelivery() {
        val ctx = InstrumentationRegistry.getInstrumentation().context
        val vectors = JSONArray(ctx.assets.open("reference-vectors.json").bufferedReader().use { it.readText() })
        for (i in 0 until vectors.length()) {
            val vector = vectors.getJSONObject(i)
            val events = vector.getJSONArray("events")
            val history = List(events.length()) { n ->
                val row = events.getJSONArray(n)
                val base = row.getJSONObject(4).let { names -> names.keys().asSequence().associateWith(names::getLong) }
                val value = if (row.isNull(3)) null else preset(row.text(3),83).normalize().first.encode()
                EventRow(record = record,author = row.text(0),revision = row.long(1),kind = row.text(2).uppercase(),
                    base = encodeBase(base),contentHash = value?.let(::hash) ?: EMPTY,value = value)
            }
            repeat(10) { seed ->
                val projected = frontier(history.shuffled(Random(seed))).projection()
                val visible = vector.getJSONArray("visible")
                assertEquals(vector.getString("name"),vector.getString("status"),projected.status)
                assertEquals(List(visible.length()) { visible.text(it) },projected.values.map(PresetValue::name).sorted())
            }
        }
    }
}
