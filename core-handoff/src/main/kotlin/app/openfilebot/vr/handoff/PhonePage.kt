package app.openfilebot.vr.handoff

/**
 * Something the headset wants a phone to open.
 *
 * @property link a `wc:` pairing link or an `ethereum:` payment link. It is never logged.
 * @property facts lines worth checking before saying yes, such as the address and the network.
 */
data class PhoneOffer(
    val heading: String,
    val explanation: String,
    val link: String,
    val button: String,
    val facts: List<Pair<String, String>> = emptyList(),
)

/**
 * The one page the headset serves. Everything is in it: no script, no font, no picture, nothing
 * fetched from anywhere, so it works on a network with no internet and tells nobody it was opened.
 */
internal object PhonePage {

    fun html(offer: PhoneOffer): String {
        val code = QrMatrix.of(offer.link)?.toSvg("QR code for your wallet app")
        val facts = offer.facts.joinToString("") { (name, value) ->
            "<dt>${name.escapeHtml()}</dt><dd>${value.escapeHtml()}</dd>"
        }
        return page(
            title = offer.heading,
            body = buildString {
                append("<h1>").append(offer.heading.escapeHtml()).append("</h1>")
                append("<p>").append(offer.explanation.escapeHtml()).append("</p>")
                append("<a class=\"go\" href=\"").append(offer.link.escapeHtml()).append("\">")
                append(offer.button.escapeHtml()).append("</a>")
                if (facts.isNotEmpty()) append("<dl>").append(facts).append("</dl>")
                if (code != null) {
                    append("<h2>On a computer?</h2><p>Scan this with your wallet app.</p>")
                    append("<div class=\"qr\">").append(code).append("</div>")
                }
                append("<h2>Or copy the link</h2><p>Paste it where your wallet app asks for one.</p>")
                append("<code>").append(offer.link.escapeHtml()).append("</code>")
                append("<p class=\"small\">This page comes from the headset next to you, and stops working when ")
                append("its code is closed.</p>")
            },
        )
    }

    /** For a wrong or missing code. It says nothing about whether anything is being offered. */
    fun notFound(): String = page(
        title = "Nothing here",
        body = "<h1>Nothing here</h1><p>Check the four characters at the end of the address in your headset. " +
            "They change each time a new code is shown.</p>",
    )

    private fun page(title: String, body: String): String =
        "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<meta name=\"robots\" content=\"noindex\">" +
            "<title>${title.escapeHtml()}</title><style>$STYLE</style></head><body><main>$body</main></body></html>"

    private const val STYLE =
        "body{margin:0;background:#1d1c1b;color:#ede8e0;font:17px/1.5 system-ui,sans-serif}" +
            "main{max-width:26rem;margin:0 auto;padding:2rem 1.25rem 3rem}" +
            "h1{font-size:1.6rem;line-height:1.25;margin:0 0 .5rem}h2{font-size:1.05rem;margin:2.25rem 0 0}" +
            "p{margin:.25rem 0 1rem;color:#cfc8bd}" +
            ".go{display:block;margin:1.5rem 0;padding:1.05rem;border-radius:99px;background:#dbbe73;color:#1d1c1b;" +
            "text-align:center;text-decoration:none;font-weight:600}" +
            ".go:focus-visible{outline:3px solid #ede8e0;outline-offset:3px}" +
            "dl{margin:0;padding:1rem;border-radius:14px;background:#2a2826}" +
            "dt{font-size:.85rem;color:#b7afa4}dd{margin:0 0 .6rem;overflow-wrap:anywhere}dd:last-child{margin:0}" +
            ".qr{padding:.75rem;border-radius:14px;background:#fff}.qr svg{display:block;width:100%;height:auto}" +
            "code{display:block;padding:1rem;border-radius:14px;background:#2a2826;overflow-wrap:anywhere;" +
            "font-size:.8rem;-webkit-user-select:all;user-select:all}.small{margin-top:2rem;font-size:.85rem}"
}

/** Enough for text and for a double-quoted attribute, the only two places text is put. */
internal fun String.escapeHtml(): String = buildString(length + 16) {
    for (c in this@escapeHtml) {
        when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(c)
        }
    }
}
