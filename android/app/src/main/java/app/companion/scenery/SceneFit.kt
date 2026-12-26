package app.companion.scenery

/** A rect in container pixels. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
}

/**
 * Scene layers are drawn with ContentScale.Crop (fill, centre, cut the overflow). An anchor is a rect
 * given as fractions (l, t, r, b) of the rendered image; this maps it to the container so a control
 * lands on the object it belongs to, whatever the phone's aspect ratio.
 */
fun cropAnchor(frac: FloatArray, imgW: Float, imgH: Float, boxW: Float, boxH: Float): Box {
    val s = maxOf(boxW / imgW, boxH / imgH)
    val dx = (boxW - imgW * s) / 2f
    val dy = (boxH - imgH * s) / 2f
    return Box(dx + frac[0] * imgW * s, dy + frac[1] * imgH * s, dx + frac[2] * imgW * s, dy + frac[3] * imgH * s)
}

/** Which of the pager's pages are worth animating: the settled page and, mid-swipe, its neighbour. */
fun visiblePages(current: Int, offsetFraction: Float, count: Int): Set<Int> = buildSet {
    add(current)
    if (offsetFraction > 0.001f && current + 1 < count) add(current + 1)
    if (offsetFraction < -0.001f && current - 1 >= 0) add(current - 1)
}
