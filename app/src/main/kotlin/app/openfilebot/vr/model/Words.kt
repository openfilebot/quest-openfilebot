package app.openfilebot.vr.model

import app.ipfsmedia.core.library.AccessState
import app.ipfsmedia.core.library.DataDao
import app.ipfsmedia.core.library.LibraryItem
import app.ipfsmedia.core.library.UserMessage
import app.ipfsmedia.core.library.countOf
import app.ipfsmedia.core.player.StageState
import app.ipfsmedia.core.player.StageStep
import haven.mobile.core.domain.TokenStandard
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/**
 * What the modules underneath report, said the way this app talks: what happened, then what to do,
 * and no word that only makes sense if you know how it works.
 */
object Words {

    val NETWORK_CODES = setOf("NETWORK_ERROR", "PLAYBACK_STREAM_ERROR", "CACHE_PROVIDER_ERROR")

    fun of(message: UserMessage): Pair<String, String?> = when (message.code) {
        in NETWORK_CODES -> "The connection was lost." to "Your place is kept. What you keep on this headset plays without one."
        "PIECE_UNAVAILABLE", "ALL_PROVIDERS_CORRUPT" ->
            "Nobody can send this right now." to "Try again later. Films you have kept still play."
        "RATE_LIMITED" -> "Too many questions in the last hour." to "What you see is still right. New uploads show up after the next refresh."
        "CANISTER_OUT_OF_CYCLES" -> "The unlock service is out of credit." to "This is not about your wallet. Whoever runs it has to top it up."
        "CANISTER_CALL_FAILED", "NO_KEY_AVAILABLE", "ATTESTATION_FAILED" ->
            "The unlock service did not answer." to "Try again in a moment."
        "SIGNING_FAILED", "INVALID_SIGNATURE_FORMAT" ->
            "It was not approved on your phone." to "Open your wallet there and try again. It only proves what you hold. It costs nothing."
        "GATE_VERIFICATION_FAILED" -> "This wallet does not hold enough to open it." to "Open its card to see what it asks for."
        "MARKET_CAP_NOT_REACHED" -> "This is not open to anyone yet." to "It opens for every member at once, when its group reaches the target."
        "PLAYBACK_DECRYPT_FAILED" -> "The file did not unlock." to "Remove it from this headset and open it again."
        "PLAYBACK_CODEC_UNSUPPORTED" -> "This headset cannot play this kind of file." to null
        "CACHE_QUOTA_EXCEEDED" -> "There is no room left for films." to "Settings, Storage: remove some, or allow more room."
        "CACHE_WRITE_FAILED", "CACHE_READ_FAILED", "CACHE_MISS", "CACHE_STALE" ->
            "The headset could not store it." to "Check how much space is free, and try again."
        "NO_PIECE_REF" -> "This upload has no file behind it." to null
        "UNSUPPORTED_GATE_METADATA" -> "This was locked in a way this version cannot open." to "Look for an update."
        "RECORD_GONE" -> "This is no longer listed." to "Uploads are listed for a limited time. Refresh to see what is there now."
        "SONG_CHANGED" -> "This album was uploaded again." to "Open the album and pick the song there."
        "PLAYBACK_FILE_MISSING" -> "The file was cleared while it was waiting." to "Try again to fetch it."
        "WALLET_NOT_CONNECTED", "NO_ADDRESS_RETURNED" -> "No wallet is signed in." to "Sign in again, then come back to this."
        "APPKIT_NOT_INITIALIZED", "CONNECT_FAILED" -> "Your phone's wallet could not be reached." to "Ask for a new code and scan it again."
        else -> "Something went wrong." to "Try again."
    }

    /** What the ring is waiting for. Null while there is nothing worth saying. */
    fun doing(stage: StageState.Working?, keyIsHere: Boolean): String? = when (stage?.step) {
        null -> null
        StageStep.CHECKING_ACCESS -> "Checking your token"
        StageStep.WAITING_FOR_WALLET -> askingWallet(keyIsHere)
        StageStep.FETCHING -> "Fetching"
        StageStep.UNLOCKING, StageStep.PREPARING -> stage?.fraction?.let { "Getting it ready, ${(it * 100).toInt()}%" } ?: "Getting it ready"
    }

    fun askingWallet(keyIsHere: Boolean): String = if (keyIsHere) "Unlocking" else "Waiting for your phone"

    /** Why a picture on the wall cannot be opened. Null when it can. */
    fun locked(item: LibraryItem): String? = when (item.access) {
        AccessState.NOT_MEMBER -> "Members of ${item.daoName ?: "its group"}"
        AccessState.NOT_OPEN_YET -> "Not open yet"
        AccessState.OPEN, AccessState.MEMBER, AccessState.UNKNOWN -> null
    }

    /** How long it can still be fetched. The end is worked out from the chain's pace, so it is roughly right. */
    fun listing(item: LibraryItem, nowMillis: Long): String? {
        if (!item.isListed) return "No longer listed"
        val hours = ((item.expiresAtMillis ?: return null) - nowMillis).coerceAtLeast(0L) / 3_600_000L
        return when {
            hours < 1 -> "Listed for less than an hour"
            hours < 48 -> "Listed for ${countOf(hours.toInt(), "more hour")}"
            else -> "Listed for ${countOf((hours / 24).toInt(), "more day")}"
        }
    }

    /** What it means that this is on the headset. [onlyWatched]: nobody asked for it to stay. */
    fun here(item: LibraryItem, onlyWatched: Boolean): String = when {
        onlyWatched && item.isListed -> "Here because you watched it. It plays with no network, until its room is needed."
        onlyWatched -> "Here because you watched it, and no longer listed. Keep it, or it goes when its room is needed."
        item.isListed -> "Kept on this headset. It plays with no network."
        else -> "Kept on this headset. It is no longer listed, but your copy stays and plays with no network."
    }

    /** `Hold 10 NIGHT`, or `Hold 2 items`. Decimals and symbol come from the token itself, once read. */
    fun rule(group: DataDao, decimals: Int?, symbol: String?): String {
        if (group.isPublicGroup) return "Open to everyone."
        val where = group.chain?.label?.let { " on $it" }.orEmpty()
        val asked = required(group)
        if (group.standard != TokenStandard.ERC20) {
            return "Hold $asked ${if (asked == BigInteger.ONE) "item" else "items"} from its collection$where."
        }
        // Without decimals the raw number is off by a factor nobody could guess. Better none than wrong.
        val amount = decimals?.let { amount(asked, it) } ?: return "Hold enough of its token$where."
        return "Hold $amount ${symbol ?: "of its token"}$where."
    }

    fun required(group: DataDao): BigInteger =
        runCatching { BigDecimal(group.threshold).setScale(0, RoundingMode.CEILING).toBigInteger() }
            .getOrDefault(BigInteger.ONE).max(BigInteger.ONE)

    /** Base units as a person writes them: no trailing zeros, at most six places. */
    fun amount(units: BigInteger, decimals: Int): String {
        val value = BigDecimal(units).movePointLeft(decimals.coerceIn(0, 77))
        val short = value.setScale(6, RoundingMode.DOWN).stripTrailingZeros()
        if (short.signum() == 0 && units.signum() > 0) return "less than 0.000001"
        return short.toPlainString()
    }
}
