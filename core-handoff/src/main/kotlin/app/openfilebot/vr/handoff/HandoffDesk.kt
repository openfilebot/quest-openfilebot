package app.openfilebot.vr.handoff

import java.security.SecureRandom

/**
 * Decides what each request gets. Kept apart from the socket so its rules can be tested.
 *
 * The code is short because someone types it on a phone with a headset in the other hand. What makes
 * short enough safe is that it lives for minutes, on one network, and that ten wrong guesses end it.
 */
internal class HandoffDesk(val code: String, private val offer: PhoneOffer) {

    class Answer(val status: String, val html: String)

    @Volatile
    private var wrong = 0

    /** Too many guesses: nothing is served any more, not even to someone who gets it right. */
    val closed: Boolean get() = wrong >= MAX_WRONG

    @Synchronized
    fun answer(requestLine: String): Answer {
        val parts = requestLine.trim().split(' ')
        if (parts.size < 2 || parts[0] != "GET") return Answer(BAD_METHOD, PhonePage.notFound())
        val path = parts[1].substringBefore('?').substringBefore('#').trim('/')
        if (!closed && path.equals(code, ignoreCase = true)) return Answer(OK, PhonePage.html(offer))
        // Browsers ask for these by themselves; they are nobody's guess. Neither is the bare address.
        val innocent = path.isEmpty() || path == "favicon.ico" || path == "robots.txt" || path.startsWith("apple-touch-icon")
        if (!innocent) wrong++
        return Answer(NOT_FOUND, PhonePage.notFound())
    }

    companion object {
        const val MAX_WRONG = 10
        const val OK = "200 OK"
        const val NOT_FOUND = "404 Not Found"
        const val BAD_METHOD = "405 Method Not Allowed"

        /** No 0 O 1 I L, 5 S, 8 B: they are read wrongly at a glance. */
        const val ALPHABET = "234679ACDEFGHJKMNPQRTUVWXYZ"
        const val CODE_LENGTH = 4

        fun newCode(random: SecureRandom): String =
            String(CharArray(CODE_LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })
    }
}
