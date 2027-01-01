package app.openfilebot.vr.model

import app.ipfsmedia.core.library.BlockClock
import app.ipfsmedia.core.library.LibraryInputs
import app.ipfsmedia.core.library.LibraryState
import app.ipfsmedia.core.library.UserMessage
import app.ipfsmedia.core.library.deriveLibrary
import app.ipfsmedia.core.player.DownloadState
import app.ipfsmedia.core.userdata.DaoStateEntity
import app.openfilebot.vr.viewing.FilmFormat
import app.openfilebot.vr.viewing.FilmMemory
import app.openfilebot.vr.viewing.Projection
import app.openfilebot.vr.viewing.Stereo
import cloud.filecoin.foc.cache.PieceRef
import haven.mobile.core.domain.ArkivStatus
import haven.mobile.core.domain.ContentCacheStatus
import haven.mobile.core.domain.MediaItem
import haven.mobile.core.domain.MediaKind
import haven.mobile.core.domain.TokenGate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigInteger

private const val TOKEN = "0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val GROUP = "BaseMainnet:$TOKEN"

private fun upload(
    id: String,
    title: String = "Film $id",
    kind: MediaKind = MediaKind.VIDEO,
    gated: Boolean = false,
    block: Long = 1_000,
    seconds: Long? = 600,
    cached: Boolean = false,
) = MediaItem(
    id = id, kind = kind, owner = "0x2222222222222222222222222222222222222222", title = title, description = null,
    mimeType = null, fileExtension = null, filenameHint = null, sizeBytes = null,
    createdAt = kotlinx.datetime.Instant.fromEpochMilliseconds(0), createdAtBlock = block, expiresAtBlock = null,
    pieceRef = PieceRef(pieceCid = "piece-$id", size = 0, providerServiceUrls = emptyList()),
    filecoinCid = null, encryptedCid = null, cidHash = null,
    gate = if (gated) TokenGate(chain = "eip155:8453", tokenAddress = TOKEN, threshold = 5.0) else null,
    isEncrypted = gated, encryptionMetadata = null, cidEncryptionMetadata = null, attestation = null,
    arkivStatus = ArkivStatus.FRESH,
    contentCacheStatus = if (cached) ContentCacheStatus.CACHED else ContentCacheStatus.UNCACHED,
    lastAccessedAt = null, durationSeconds = seconds,
)

private fun libraryOf(vararg media: MediaItem, member: Boolean = false, kept: Set<String> = emptySet()): LibraryState = deriveLibrary(
    LibraryInputs(
        walletAddress = "0x1111111111111111111111111111111111111111",
        media = media.toList(),
        keptRecordKeys = kept,
        clock = BlockClock(headBlock = 1_000, observedAtMillis = 0),
        daoStates = listOf(
            DaoStateEntity(
                daoKey = GROUP,
                membership = if (member) DaoStateEntity.MEMBER else DaoStateEntity.NOT_MEMBER,
                checkedAtMs = 1, title = "Night Shift", about = null,
            ),
        ),
    ),
)

class LibraryTest {

    @Test
    fun `a search can expand from an empty channel without changing the query`() {
        val state = libraryOf(upload("a", "North light"), upload("b", "North ridge"), upload("c", "East"))
        fun results(channel: Channel) = Library.wallResults(state, channel, SortBy.NAME, "north", 0)
        val kept = results(Channel.Kept)
        assertTrue(kept.items.isEmpty())
        assertEquals(2, kept.matchesInAll)
        assertEquals(setOf("a", "b"), results(Channel.All).items.map { it.id }.toSet())
        assertEquals(0, Library.wallResults(state, Channel.Music, SortBy.NEWEST, "missing", 0).matchesInAll)
    }

    @Test
    fun `what opens comes before what does not`() {
        val state = libraryOf(upload("locked", gated = true, block = 9_000), upload("open", block = 1))
        assertEquals(listOf("open", "locked"), Library.wall(state, Channel.All, SortBy.NEWEST, "", 0).map { it.id })
    }

    @Test
    fun `sorting by name and by length`() {
        val state = libraryOf(upload("1", "beta", seconds = 60), upload("2", "Alpha", seconds = 30), upload("3", "gamma", seconds = 90))
        assertEquals(listOf("Alpha", "beta", "gamma"), Library.wall(state, Channel.All, SortBy.NAME, "", 0).map { it.title })
        assertEquals(listOf("gamma", "beta", "Alpha"), Library.wall(state, Channel.All, SortBy.LONGEST, "", 0).map { it.title })
        assertEquals(listOf("Alpha", "beta", "gamma"), Library.wall(state, Channel.All, SortBy.SHORTEST, "", 0).map { it.title })
    }

    @Test
    fun `only what was asked for is called kept`() {
        val state = libraryOf(upload("mine", cached = true), upload("seen", cached = true), upload("away"), kept = setOf("mine", "away"))
        fun text(id: String) = Library.caption(state.item(id)!!, null, null).text
        assertTrue(text("mine").endsWith("kept"), text("mine"))
        assertTrue(text("seen").endsWith("on headset"), text("seen"))
        assertTrue("kept" !in text("away"), text("away"))
        // Both play with no network, which is what the channel is for.
        assertEquals(setOf("mine", "seen"), Library.wall(state, Channel.Kept, SortBy.NEWEST, "", 0).map { it.id }.toSet())
    }

    @Test
    fun `a card says how long a film can still be fetched`() {
        val hour = 1_800L
        fun left(blocks: Long) = Words.listing(libraryOf(upload("1").copy(expiresAtBlock = 1_000 + blocks)).item("1")!!, 0)
        assertEquals("Listed for 3 more days", left(75 * hour))
        assertEquals("Listed for 47 more hours", left(47 * hour))
        assertEquals("Listed for 1 more hour", left(hour))
        assertEquals("Listed for less than an hour", left(10))
        assertEquals("Listed for less than an hour", left(-10))
        assertNull(Words.listing(libraryOf(upload("1")).item("1")!!, 0))
    }

    @Test
    fun `a kept film that is no longer listed says so and stays`() {
        val gone = upload("1", cached = true).copy(arkivStatus = ArkivStatus.EXPIRED, expiresAtBlock = 10)
        val item = libraryOf(gone, kept = setOf("1")).item("1")!!
        assertEquals("No longer listed", Words.listing(item, 0))
        assertTrue("your copy stays" in Words.here(item, onlyWatched = false))
        assertTrue("Keep it" in Words.here(item, onlyWatched = true))
    }

    @Test
    fun `channels narrow the wall`() {
        val state = libraryOf(
            upload("film"), upload("album", kind = MediaKind.AUDIO), upload("kept", cached = true), upload("member", gated = true),
            member = true,
        )
        fun on(channel: Channel, seen: Long = 0) = Library.wall(state, channel, SortBy.NEWEST, "", seen).map { it.id }.toSet()
        assertEquals(setOf("album"), on(Channel.Music))
        assertEquals(setOf("kept"), on(Channel.Kept))
        assertEquals(setOf("member"), on(Channel.Group(GROUP)))
        // Nothing is new on the first visit, or everything would be.
        assertEquals(emptySet<String>(), on(Channel.New))
        assertEquals(4, on(Channel.New, seen = 500).size)
    }

    @Test
    fun `search finds by name and keeps to the channel`() {
        val state = libraryOf(upload("1", "Night Train"), upload("2", "Day Train", kind = MediaKind.AUDIO), upload("3", "Harbour"))
        assertEquals(setOf("1", "2"), Library.wall(state, Channel.All, SortBy.NEWEST, "train", 0).map { it.id }.toSet())
        assertEquals(setOf("2"), Library.wall(state, Channel.Music, SortBy.NEWEST, "train", 0).map { it.id }.toSet())
    }

    @Test
    fun `a line of films starts where it was pressed and leaves out what cannot open`() {
        val state = libraryOf(upload("a"), upload("locked", gated = true), upload("music", kind = MediaKind.AUDIO), upload("b"))
        val shelf = Library.wall(state, Channel.All, SortBy.NAME, "", 0)
        val (line, at) = Library.lineFrom(state.item("b")!!, shelf)
        assertEquals(listOf("a", "b"), line.map { it.recordKey })
        assertEquals(1, at)
    }

    @Test
    fun `the line under a picture says what matters most`() {
        val state = libraryOf(upload("x", "Dive VR180"), upload("locked", gated = true))
        val item = state.item("x")!!
        assertEquals("Members of Night Shift", Library.caption(state.item("locked")!!, null, null).text)
        assertEquals("Being kept", Library.caption(item, null, DownloadState.Running).text)
        val started = FilmMemory(positionMs = 60_000, durationMs = 600_000)
        assertEquals("9 min left", Library.caption(item, started, null).text)
        assertEquals("180° · 10 min", Library.caption(item, null, null).text)
        assertEquals("180° · 10 min · watched", Library.caption(item, FilmMemory(watched = true), null).text)
        // A choice the viewer made outranks the name.
        val chosen = FilmMemory(format = FilmFormat(Projection.DOME_180, Stereo.SIDE_BY_SIDE))
        assertEquals("180° 3D · 10 min", Library.caption(item, chosen, null).text)
        assertNull(Library.badge(item, FilmMemory(format = FilmFormat.FLAT_2D)))
    }

    @Test
    fun `groups come with their names, open ones first`() {
        val state = libraryOf(upload("locked", gated = true), upload("open"))
        val shelves = Library.shelves(Library.wall(state, Channel.All, SortBy.NEWEST, "", 0), Grouping.GROUPS)
        assertEquals(listOf("Open to everyone", "Night Shift"), shelves.map { it.name })
    }
}

class WordsTest {

    @Test
    fun `amounts read like amounts`() {
        assertEquals("1.5", Words.amount(BigInteger("1500000"), 6))
        assertEquals("10", Words.amount(BigInteger("10000000000000000000"), 18))
        assertEquals("0", Words.amount(BigInteger.ZERO, 18))
        assertEquals("less than 0.000001", Words.amount(BigInteger.ONE, 18))
        assertEquals("100", Words.amount(BigInteger("100"), 0))
    }

    @Test
    fun `a rule never shows an amount it is not sure of`() {
        val group = libraryOf(upload("x", gated = true)).dao(GROUP)!!
        assertEquals(BigInteger("5"), Words.required(group))
        assertEquals("Hold enough of its token on Base.", Words.rule(group, null, null))
        assertEquals("Hold 5 NIGHT on Base.", Words.rule(group, 0, "NIGHT"))
    }

    @Test
    fun `no failure is passed on in somebody else's words`() {
        val codes = Words.NETWORK_CODES + setOf("PIECE_UNAVAILABLE", "SIGNING_FAILED", "RECORD_GONE", "SOMETHING_NEW")
        for (code in codes) {
            val (what, todo) = Words.of(UserMessage("canister 3gzy3 trapped on DataDAO", "Install MetaMask", code))
            for (word in listOf("canister", "DataDAO", "MetaMask", "Arkiv", "IPFS")) {
                assertTrue(word !in what && word !in todo.orEmpty(), "$code says $word")
            }
        }
    }
}
