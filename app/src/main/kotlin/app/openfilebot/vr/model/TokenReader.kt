package app.openfilebot.vr.model

import haven.mobile.core.collections.EvmEndpoints
import haven.mobile.core.domain.HavenChain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.util.concurrent.TimeUnit

/** What an address holds of one token, and how that token counts itself. Null: it did not say. */
data class TokenReading(val held: BigInteger?, val decimals: Int?, val symbol: String?)

/**
 * Reads a token's balance, decimals and symbol: three questions in one request, to the same public
 * nodes that already answer "is this wallet a member". Balances are public; nothing is signed and
 * nothing is sent but the address and the token.
 */
class TokenReader(private val endpoints: EvmEndpoints) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    /** Throws when the node cannot be reached; a question it cannot answer is null instead. */
    suspend fun read(chain: HavenChain, token: String, owner: String): TokenReading = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(endpoints.rpcUrl(chain))
            .post(TokenCalls.batch(token, owner).toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            TokenCalls.parse(response.body?.string().orEmpty())
        }
    }
}

/** The wire format, apart from the wire so that it can be tested. */
internal object TokenCalls {
    private const val BALANCE_OF = "0x70a08231"
    private const val DECIMALS = "0x313ce567"
    private const val SYMBOL = "0x95d89b41"

    fun batch(token: String, owner: String): String {
        val who = owner.trim().removePrefix("0x").lowercase()
        require(who.length == 40 && who.all { it.isDigit() || it in 'a'..'f' }) { "not an address" }
        val calls = listOf(BALANCE_OF + who.padStart(64, '0'), DECIMALS, SYMBOL)
        val all = JSONArray()
        calls.forEachIndexed { id, data ->
            all.put(
                JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "eth_call").put(
                    "params",
                    JSONArray().put(JSONObject().put("to", token.trim()).put("data", data)).put("latest"),
                ),
            )
        }
        return all.toString()
    }

    /** Answers may come back in any order, so they are matched by id. */
    fun parse(body: String): TokenReading {
        val answers = HashMap<Int, String>()
        val all = runCatching { JSONArray(body) }.getOrElse { throw IllegalStateException("not an answer") }
        for (i in 0 until all.length()) {
            val answer = all.optJSONObject(i) ?: continue
            val result = answer.optString("result").removePrefix("0x")
            if (result.isNotEmpty() && !answer.has("error")) answers[answer.optInt("id", -1)] = result
        }
        return TokenReading(
            held = answers[0]?.let(::number),
            // A collection has none, and says so by failing.
            decimals = answers[1]?.let(::number)?.takeIf { it.bitLength() <= 8 }?.toInt()?.takeIf { it <= 77 },
            symbol = answers[2]?.let(::text),
        )
    }

    private fun number(hex: String): BigInteger? = hex.take(64).toBigIntegerOrNull(16)

    /** Modern tokens answer with a length and then the text; a few old ones with 32 bytes of it. */
    private fun text(hex: String): String? {
        val bytes = runCatching { hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull() ?: return null
        val raw = if (bytes.size >= 96) {
            val length = number(hex.substring(64, 128))?.takeIf { it.bitLength() < 16 }?.toInt() ?: return null
            bytes.copyOfRange(64, (64 + length).coerceAtMost(bytes.size))
        } else {
            bytes.takeWhile { it != 0.toByte() }.toByteArray()
        }
        // It is somebody else's text and goes on a surface: plain, short, or not at all.
        return String(raw, Charsets.UTF_8).filter { it.isLetterOrDigit() || it in " .-_$" }.trim().take(16).ifEmpty { null }
    }
}
