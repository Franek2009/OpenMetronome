package org.openmetronome.ui.theme

import kotlin.math.pow
import kotlin.math.roundToInt

internal const val DEFAULT_THEME = "open-green"

internal data class Palette(val id: String, val name: String, val colors: List<Int>) {
    init {
        require(name.isNotBlank() && name.length <= 40 && name.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' })
        require(colors.size == 4 && colors.all { it ushr 24 == 255 })
    }
    val background get() = colors[0]
    val panel get() = colors[1]
    // Keep the stored colors intact. Both surfaces must admit the same text polarity.
    private val target = foreground(background)
    val surface = when {
        contrast(panel, target) >= 4.5 -> panel
        else -> mix(background, target, .05).takeIf { contrast(it, target) >= 4.5 } ?: background
    }
    private fun onBoth(color: Int, minimum: Double): Int {
        for (i in 0..100) {
            val candidate = mix(color, target, i / 100.0)
            if (contrast(candidate, background) >= minimum && contrast(candidate, surface) >= minimum) return candidate
        }
        // Mid-grey surfaces can support 4.5:1 but not 7:1.
        return target
    }
    val accent = onBoth(colors[2], 3.05)
    val primary = onBoth(colors[2], 4.5)
    val error = onBoth(0xffdf403b.toInt(), 4.5)
    val pulse = onBoth(colors[3], 3.05)
    val ink = onBoth(mix(target, colors[2], .06), 7.0)
    val muted = onBoth(mix(background, ink, .68), 4.5)
    val line = onBoth(mix(background, ink, .45), 3.0)
    val track = mix(background, ink, .15).takeIf { contrast(it, accent) >= 3.0 } ?: background
}

internal fun rgb(code: String): Int {
    require(code.matches(Regex("#[0-9a-fA-F]{6}")))
    return code.drop(1).toInt(16) or -0x1000000
}

internal fun mix(a: Int, b: Int, amount: Double): Int {
    fun channel(shift: Int) = (((a ushr shift and 255) * (1 - amount) + (b ushr shift and 255) * amount).roundToInt() shl shift)
    return -0x1000000 or channel(16) or channel(8) or channel(0)
}

private fun luminance(value: Int): Double {
    fun linear(shift: Int): Double {
        val x = (value ushr shift and 255) / 255.0
        return if (x <= .04045) x / 12.92 else ((x + .055) / 1.055).pow(2.4)
    }
    return .2126 * linear(16) + .7152 * linear(8) + .0722 * linear(0)
}

internal fun contrast(first: Int, second: Int): Double {
    val a = luminance(first) + .05
    val b = luminance(second) + .05
    return maxOf(a, b) / minOf(a, b)
}

internal fun foreground(bg: Int) = if (luminance(bg) > .179) -0x1000000 else -1

internal fun readable(color: Int, bg: Int, minimum: Double): Int {
    val target = foreground(bg)
    for (i in 0..100) {
        val candidate = mix(color, target, i / 100.0)
        if (contrast(candidate, bg) >= minimum) return candidate
    }
    return target
}

internal val builtins = listOf(
    Palette("arch-btw", "Arch BTW", listOf("#0B1119", "#192534", "#1793D1", "#75DCFF").map(::rgb)),
    Palette("contrabass", "Kontrabas", listOf("#24160F", "#493023", "#C58B48", "#FFE0A3").map(::rgb)),
    Palette("open-green", "Open Green", listOf("#0D1610", "#1B2B20", "#32D36B", "#83FF9D").map(::rgb)),
    Palette("grandmaster", "Arcymistrz", listOf("#252822", "#3C4235", "#91B568", "#F4E8D0").map(::rgb)),
    Palette("redstone", "Redstone", listOf("#181818", "#343434", "#D52C2C", "#FF6655").map(::rgb)),
    Palette("pure-dark", "Czysta ciemność", listOf("#121212", "#242424", "#AAAAAA", "#FFFFFF").map(::rgb)),
    Palette("pure-light", "Czysta jasność", listOf("#F5F5F5", "#FFFFFF", "#555555", "#111111").map(::rgb)),
    Palette("amoled", "AMOLED", listOf("#000000", "#111111", "#777777", "#FFFFFF").map(::rgb)),
    Palette("graphite", "Grafit", listOf("#1C2025", "#30363D", "#8C99A8", "#E1E8EF").map(::rgb)),
    Palette("ivory", "Kość słoniowa", listOf("#F4EFE4", "#FFFDF6", "#9D805C", "#674C30").map(::rgb)),
    Palette("cyberpunk", "Cyberpunk", listOf("#100D20", "#251A38", "#FF39B5", "#00F5FF").map(::rgb)),
    Palette("terminal", "Terminal", listOf("#050B05", "#102010", "#249F40", "#39FF14").map(::rgb)),
    Palette("holographic", "Hologram", listOf("#14112C", "#29244C", "#A58BFF", "#8DF4FF").map(::rgb)),
    Palette("blueprint", "Światłokopia", listOf("#102B4C", "#1B416A", "#65B9FF", "#E5F5FF").map(::rgb)),
    Palette("liquid-glass", "Płynne szkło", listOf("#142C39", "#365362", "#85B9CF", "#D7F8FF").map(::rgb)),
    Palette("ocean", "Ocean", listOf("#061C30", "#123A53", "#168EBA", "#6FE9F5").map(::rgb)),
    Palette("forest", "Las", listOf("#14231B", "#293F30", "#709B63", "#C6E5A4").map(::rgb)),
    Palette("sunset", "Zachód słońca", listOf("#301B32", "#542B43", "#EF785C", "#FFCE80").map(::rgb)),
    Palette("arctic", "Arktyka", listOf("#E4F0F6", "#F8FCFF", "#589BBF", "#175F8C").map(::rgb)),
    Palette("desert", "Pustynia", listOf("#E6D0AD", "#F4E5CE", "#C58D4D", "#8B4F28").map(::rgb)),
    Palette("vintage", "Vintage", listOf("#29241C", "#484032", "#B99B62", "#FFE3A0").map(::rgb)),
    Palette("jazz-club", "Klub jazzowy", listOf("#210F18", "#42202D", "#BC9650", "#FFE4A0").map(::rgb)),
    Palette("grand-piano", "Fortepian", listOf("#080808", "#242424", "#D1C8B8", "#FFFFFF").map(::rgb)),
    Palette("studio", "Studio", listOf("#181C22", "#2D333B", "#E5A33B", "#68ED9C").map(::rgb)),
    Palette("art-deco", "Art déco", listOf("#102522", "#203B35", "#C5A35D", "#FFE5A1").map(::rgb)),
    Palette("pastel", "Pastele", listOf("#F2EAF5", "#FFF6FA", "#B39BCB", "#8255A6").map(::rgb)),
    Palette("retro-lcd", "Retro LCD", listOf("#222820", "#A7B68B", "#536342", "#182612").map(::rgb)),
    Palette("high-contrast", "Wysoki kontrast", listOf("#000000", "#202020", "#FFFF00", "#FFFFFF").map(::rgb)),
    Palette("candy", "Landrynka", listOf("#FFF0F5", "#FFFFFF", "#FF65A3", "#B32EC9").map(::rgb)),
    Palette("galaxy", "Galaktyka", listOf("#09091D", "#211C40", "#805BDF", "#E5BDFF").map(::rgb)),
)

internal data class Appearance(
    val manual: String = DEFAULT_THEME, val day: String = "ivory", val night: String = DEFAULT_THEME,
    val automatic: Boolean = false, val custom: List<Palette> = emptyList(),
) {
    fun find(id: String) = (builtins + custom).firstOrNull { it.id == id } ?: builtins.first { it.id == DEFAULT_THEME }
    fun current(dark: Boolean) = find(if (!automatic) manual else if (dark) night else day)
    fun choose(id: String, dark: Boolean) = when {
        !automatic -> copy(manual = id)
        dark -> copy(night = id)
        else -> copy(day = id)
    }
    fun remove(id: String) = copy(
        manual = if (manual == id) DEFAULT_THEME else manual,
        night = if (night == id) DEFAULT_THEME else night,
        day = if (day == id) "ivory" else day,
        custom = custom.filterNot { it.id == id },
    )
}

internal fun suggest(seeds: List<Int>, style: Int, variant: Int): List<Int> {
    require(seeds.size in 1..3 && style in 0..2)
    fun seed(index: Int) = seeds[(variant + minOf(index, seeds.lastIndex)) % seeds.size]
    val fraction = (variant % 5) * .065
    val base = if (style == 2) -1 else 0xff050609.toInt()
    val tint = mix(seed(0), seed(2), fraction)
    return listOf(
        mix(base, tint, listOf(.115, .065, .105)[style] + fraction * .13),
        mix(base, mix(tint, seed(1), .26), listOf(.245, .19, .035)[style] + fraction * .15),
        mix(if (style == 0) seed(1) else seed(0), if (style == 2) 0xff101416.toInt() else -1,
            listOf(.21, .025, .22)[style] + fraction * .5),
        mix(if (style == 1) seed(1) else seed(2), if (style == 2) 0xff090b15.toInt() else -1,
            if (style == 2) .41 else .54 - fraction),
    )
}
