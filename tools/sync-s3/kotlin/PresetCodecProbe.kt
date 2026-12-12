package sync.s3

import org.openmetronome.data.ConfigCodec
import org.openmetronome.data.Preset
import org.openmetronome.domain.model.MetronomeConfig
import java.util.Base64
import java.util.UUID

private val supportedKeys = ConfigCodec.encode(MetronomeConfig()).lineSequence()
    .map { it.substringBefore('=') }.toSet()

private fun canonicalUuid(text: String): String = UUID.fromString(text).toString().also {
    require(it == text)
}

private fun validate(fields: List<String>): List<String> {
    require(fields.size == 5)
    val (mode, id, label, payload, availableFixture) = fields
    require(mode == "local" || mode == "import")
    require(payload.length <= 16384)
    val keys = payload.lineSequence().filter { it.isNotBlank() }.map { it.substringBefore('=') }.toList()
    require(keys.size == keys.toSet().size && keys.all { it in supportedKeys })
    val name = label.trim()
    require(name.isNotEmpty() && name.length <= 120)
    val decoded = ConfigCodec.decode(payload)
    val sample = decoded.sound.customSampleId
    if (sample != null) {
        require(mode == "local" && canonicalUuid(availableFixture) == sample)
    }
    val canonical = ConfigCodec.encode(decoded)
    if (mode == "import") require(label == name && payload == canonical)
    // Timestamps are local metadata. No clock selects a replicated revision.
    val preset = Preset(canonicalUuid(id), name, canonical, 0, 0)
    return listOf(if (sample == null) "portable" else "local-only", preset.name, preset.config)
}

fun main() {
    val decoder = Base64.getDecoder()
    val encoder = Base64.getEncoder()
    generateSequence(::readlnOrNull).forEach { line ->
        try {
            require(line.length <= 100_000)
            val pieces = line.split('\t').map { decoder.decode(it).decodeToString(throwOnInvalidSequence = true) }
            val result = validate(pieces).joinToString("\t") { encoder.encodeToString(it.encodeToByteArray()) }
            println(result)
        } catch (_: IllegalArgumentException) {
            println("REJECTED")
        } catch (_: java.nio.charset.CharacterCodingException) {
            println("REJECTED")
        }
    }
}
