package app.companion.ui

/**
 * Pad layout that fills the deck: tries 2..6 columns for the biggest square pad that fits [w] x [h] (all dp,
 * [gap] between pads), capped at [max]; among near-ties (within 10%) the most columns wins, so the grid fills the width. Returns (columns, pad size), or null when even the best
 * fit is under [min] (many sounds): the caller then uses fixed-size pads and scrolls.
 */
fun fitPads(n: Int, w: Float, h: Float, gap: Float, min: Float = 88f, max: Float = 168f): Pair<Int, Float>? {
    if (n <= 0 || w <= 0f || h <= 0f) return null
    val fits = (2..6).map { c -> val r = (n + c - 1) / c; c to minOf((w - (c - 1) * gap) / c, (h - (r - 1) * gap) / r, max) }
    val top = fits.maxOf { it.second }
    return fits.last { it.second >= top * 0.9f }.takeIf { it.second >= min }
}
