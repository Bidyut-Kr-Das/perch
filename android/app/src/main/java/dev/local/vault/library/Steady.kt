package dev.local.vault.library

import kotlin.math.abs
import kotlin.math.max

/** Where the cover is on the screen, in pixels. */
data class Frame(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
}

/**
 * Decides when to take the picture: the same cover, with readable text, held still for [holdMs].
 * Feed it every camera frame; it answers how far along the hold is, and 1 means take it.
 */
class Steady(private val holdMs: Long = 650) {
    /** The clearest text seen during this hold. */
    var best: List<Block>? = null
        private set
    private var anchor: Frame? = null
    private var since = 0L
    private var lastSeen = 0L
    private var skip: Set<String> = emptySet()
    private var goneSince: Long? = null

    /** Start over. [skip] is a cover just dealt with: it does not count again until it was out of view for a second. */
    fun reset(skip: List<Block> = emptyList()) {
        best = null; anchor = null; goneSince = null
        this.skip = words(skip)
    }

    fun see(frame: Frame?, text: List<Block>, now: Long): Float {
        val words = words(text)
        if (frame == null || words.isEmpty()) {
            val gone = goneSince ?: now.also { goneSince = it }
            if (now - gone >= 1000) skip = emptySet()
            // The detectors blink now and then; only a real gap breaks the hold.
            if (now - lastSeen > 300) { anchor = null; best = null }
            return progress(now).coerceAtMost(0.99f)
        }
        goneSince = null
        if (skip.isNotEmpty() && words.count { it in skip } * 2 >= words.size) return 0f
        lastSeen = now
        val a = anchor
        // Measured from where the hold began, so a slow slide counts as moving too.
        if (a == null || moved(a, frame)) { anchor = frame; since = now; best = null }
        if (letters(text) > letters(best.orEmpty())) best = text
        return progress(now)
    }

    private fun progress(now: Long) = if (anchor == null) 0f else ((now - since).toFloat() / (if (back()) 4 * holdMs else holdMs)).coerceIn(0f, 1f)

    /** So much text is the back of a book: its barcode is worth a longer wait. */
    private fun back() = best.orEmpty().sumOf { it.text.trim().split(Regex("\\s+")).size } > 60

    private fun moved(a: Frame, b: Frame): Boolean {
        val across = max(abs(a.left - b.left), abs(a.right - b.right)) / a.width.coerceAtLeast(1f)
        val down = max(abs(a.top - b.top), abs(a.bottom - b.bottom)) / a.height.coerceAtLeast(1f)
        return max(across, down) > 0.12f
    }

    private fun letters(b: List<Block>) = b.sumOf { l -> l.text.count(Char::isLetter) }
    private fun words(b: List<Block>) = b.flatMap { it.text.lowercase().split(Regex("[^\\p{L}]+")) }.filter { it.length >= 3 }.toSet()
}
