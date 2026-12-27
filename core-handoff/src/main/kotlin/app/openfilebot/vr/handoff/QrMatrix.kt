package app.openfilebot.vr.handoff

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** A QR code as data, quiet zone included: the headset draws it with Compose, the phone page as SVG. */
class QrMatrix internal constructor(val size: Int, private val dark: BooleanArray) {

    /** A stretch of dark cells in one row. Drawing stretches instead of cells leaves no hairlines. */
    data class Run(val x: Int, val y: Int, val length: Int)

    init {
        require(dark.size == size * size) { "a $size × $size code needs ${size * size} cells" }
    }

    operator fun get(x: Int, y: Int): Boolean = dark[y * size + x]

    val runs: List<Run> = buildList {
        val n = this@QrMatrix.size
        for (y in 0 until n) {
            var x = 0
            while (x < n) {
                if (!dark[y * n + x]) {
                    x++
                    continue
                }
                val from = x
                while (x < n && dark[y * n + x]) x++
                add(Run(from, y, x - from))
            }
        }
    }

    /** One path on a white square, with no size of its own: the page decides. */
    fun toSvg(label: String): String {
        val path = runs.joinToString("") { "M${it.x} ${it.y}h${it.length}v1h-${it.length}z" }
        return """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $size $size" """ +
            """shape-rendering="crispEdges" role="img" aria-label="${label.escapeHtml()}">""" +
            """<rect width="$size" height="$size" fill="#fff"/><path d="$path" fill="#000"/></svg>"""
    }

    companion object {
        /** Cells of white around the code. Scanners need them to find its corners. */
        const val QUIET_ZONE = 2

        /** Null when [payload] is empty or too long; callers always show the link as text as well. */
        fun of(payload: String): QrMatrix? = runCatching {
            val bits = MultiFormatWriter().encode(
                payload,
                BarcodeFormat.QR_CODE,
                1,
                1,
                mapOf(
                    EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                    EncodeHintType.MARGIN to QUIET_ZONE,
                    EncodeHintType.CHARACTER_SET to "UTF-8",
                ),
            )
            QrMatrix(bits.width, BooleanArray(bits.width * bits.height) { bits[it % bits.width, it / bits.width] })
        }.getOrNull()
    }
}
