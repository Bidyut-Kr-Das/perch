package dev.local.vault.ui

/** Indian grouping: 1234567 paise -> "₹12,345.67", whole rupees drop the decimals. */
fun formatRupees(paise: Long): String {
    if (paise < 0) return "-" + formatRupees(-paise)
    return "₹" + groupIndian(paise / 100) + (paise % 100).let { if (it == 0L) "" else ".%02d".format(it) }
}

fun groupIndian(n: Long): String {
    if (n < 0) return "-" + groupIndian(-n)
    val s = n.toString()
    if (s.length <= 3) return s
    val head = s.dropLast(3)
    return head.reversed().chunked(2).joinToString(",").reversed() + "," + s.takeLast(3)
}

/** Short form for tiles, in Indian units: 45650 rupees -> "45.6K", 250000 -> "2.5L", 12000000 -> "1.2Cr". */
fun compactRupees(paise: Long): String {
    val r = paise / 100.0
    fun f(x: Double) = if (x >= 100) "%.0f".format(x) else "%.1f".format(x).removeSuffix(".0")
    return when {
        r >= 1e7 -> f(r / 1e7) + "Cr"
        r >= 1e5 -> f(r / 1e5) + "L"
        r >= 1e3 -> f(r / 1e3) + "K"
        else -> "%.0f".format(r)
    }
}
