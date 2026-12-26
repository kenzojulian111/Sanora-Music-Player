package com.sonora.ui.replay

import com.sonora.data.history.ReplayYear
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class ReplayThemeSpec(val year: Int) {
    val waveSeed = year * 0x45d9f3b
    val waveDirection = if (year % 2 == 0) 1 else -1
    val cardAccentStyle = year.mod(3)
    val badgeShape = year.mod(2)
    val displayWordmark = if (badgeShape == 0) "$year REPLAY" else "REPLAY '${ReplayYear(year).short}"
    val palette = when (year) {
        2025 -> listOf(0x7764FF, 0xFF98CA, 0x67EAFF, 0xFFF2D9)
        2026 -> listOf(0x8052FF, 0x72FFE0, 0xFFBC63, 0xD3FF59)
        2027 -> listOf(0xFF906F, 0x078889, 0xFFDE96, 0xFFE1D7)
        2028 -> listOf(0xEE2356, 0x365AFF, 0xB5F4FF, 0xEDF4FF)
        else -> listOf(0, 54, 166, 197).mapIndexed { i, offset ->
            val hue = (year * 137.508 + offset).mod(360.0)
            val light = .60 + .07 * i
            fun channel(n: Int): Int {
                val k = (n + hue / 30) % 12
                return (255 * (light - .88 * (1 - light) * (abs(k - 6) - 3).coerceIn(-1.0, 1.0))).roundToInt()
            }
            (channel(0) shl 16) or (channel(8) shl 8) or channel(4)
        }
    }.map { it or -0x1000000 }
}
