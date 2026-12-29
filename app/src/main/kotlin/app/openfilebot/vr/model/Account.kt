package app.openfilebot.vr.model

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.ipfsmedia.core.library.DataDao
import app.ipfsmedia.core.library.LibraryRepository
import app.ipfsmedia.core.library.shortAddress
import app.ipfsmedia.core.userdata.DaoStateEntity
import app.ipfsmedia.core.userdata.UserDataRepository
import app.openfilebot.vr.handoff.HandoffServer
import app.openfilebot.vr.handoff.PhoneOffer
import app.openfilebot.vr.handoff.QrMatrix
import haven.mobile.core.domain.TokenStandard
import haven.mobile.core.security.SecurityCleanup
import haven.mobile.core.wallet.WalletConfig
import haven.mobile.core.wallet.WalletIdentity
import haven.mobile.core.wallet.WalletSession
import haven.mobile.core.wallet.WalletSessionImpl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.math.BigInteger

/** Where asking a phone's wallet stands. */
sealed interface PhoneLink {
    data object Idle : PhoneLink
    data object Starting : PhoneLink

    /** [link] lets whoever has it offer *their* wallet to this headset. Shown, never logged. */
    data class Ready(val link: String, val code: QrMatrix?) : PhoneLink
    data class Failed(val what: String, val todo: String?) : PhoneLink
}

/** Watching an address for the token that opens a group. */
data class Deposit(
    val group: DataDao,
    val owner: String,
    val needed: BigInteger,
    val reading: TokenReading? = null,
    /** The last look failed. What was read before still stands. */
    val trouble: Boolean = false,
    val arrived: Boolean = false,
) {
    val missing: BigInteger get() = (needed - (reading?.held ?: BigInteger.ZERO)).max(BigInteger.ZERO)

    /**
     * What a wallet app opens to send exactly this, already filled in (EIP-681). A collection's items
     * each have their own number, which nobody here can know, so there it is only the address.
     */
    val link: String
        get() {
            val network = group.chain?.chainId ?: return owner
            return if (group.standard == TokenStandard.ERC20) {
                "ethereum:${group.tokenAddress}@$network/transfer?address=$owner&uint256=${missing.max(BigInteger.ONE)}"
            } else {
                "ethereum:$owner@$network"
            }
        }
}

/**
 * Who is watching: signing in with a phone, making a wallet on the headset, and the tokens and twelve
 * words that come with one.
 *
 * Two wallets, one difference that matters: the phone's is asked before it signs anything, and the
 * headset's can sign nothing but unlock requests for its own address.
 */
@Stable
class Account(
    private val scope: CoroutineScope,
    private val context: Context,
    private val wallet: WalletSession,
    private val config: WalletConfig,
    private val library: LibraryRepository,
    private val userData: UserDataRepository,
    private val cleanup: SecurityCleanup,
    private val tokens: TokenReader,
    private val server: HandoffServer,
    /** Drops the theatres kept for a wallet that is leaving. */
    private val forgetTheatres: suspend (String) -> Unit,
    /** Asks for the headset's own lock, when it has one. */
    private val confirmOwner: ((Boolean) -> Unit) -> Unit,
) {
    val address: StateFlow<String?> get() = wallet.address
    val identities: StateFlow<List<WalletIdentity>> get() = wallet.identities
    val active: StateFlow<WalletIdentity?> get() = wallet.activeIdentity
    val live: StateFlow<Boolean> get() = wallet.isLive
    val backedUp: StateFlow<Boolean> get() = wallet.deviceBackupConfirmed

    /** Where a phone on the same Wi-Fi can open what the code says. Null when it cannot. */
    val page: StateFlow<String?> get() = server.address

    /** False in a build with no WalletConnect project: the phone door is shut and says so. */
    val phonesWork: Boolean = config.projectId.isNotBlank()

    var phone: PhoneLink by mutableStateOf(PhoneLink.Idle)
        private set
    var making: Boolean by mutableStateOf(false)
        private set
    var deposit: Deposit? by mutableStateOf(null)
        private set

    /** On show right now, and nowhere else. */
    var words: List<String>? by mutableStateOf(null)
        private set
    var trouble: String? by mutableStateOf(null)
        private set
    var removing: Boolean by mutableStateOf(false)
        private set

    private var asking: Job? = null
    private var watching: Job? = null

    fun isHere(identity: WalletIdentity?): Boolean = identity?.connector == WalletSessionImpl.DEVICE_CONNECTOR

    // ── A phone's wallet ────────────────────────────────────────────────────────────────────

    /**
     * Shows a code and waits for a phone to say yes. [again] is for a wallet that is known here but
     * not connected right now. [onDone] gets the address that answered, which may not be the one hoped for.
     */
    fun askPhone(again: Boolean, onDone: (String) -> Unit) {
        stopAsking()
        if (!phonesWork) {
            phone = PhoneLink.Failed(
                "This version cannot talk to a phone.",
                "It was built without a WalletConnect project. Making a wallet here still works.",
            )
            return
        }
        phone = PhoneLink.Starting
        asking = scope.launch {
            val links = launch {
                wallet.pairingUri.collect { link ->
                    if (link == null) return@collect
                    val code = withContext(Dispatchers.Default) { QrMatrix.of(link) }
                    phone = PhoneLink.Ready(link, code)
                    withContext(Dispatchers.IO) { server.offer(signInOffer(link)) }
                }
            }
            val answer = runCatching { if (again) wallet.reconnect() else wallet.connectNewIdentity() }
                .getOrElse { if (it is CancellationException) throw it else Result.failure<String>(it) }
            links.cancel()
            server.close()
            answer.onSuccess { address ->
                phone = PhoneLink.Idle
                onDone(address)
            }.onFailure { error ->
                Timber.w(error, "the phone's wallet did not connect")
                phone = PhoneLink.Failed("Your phone did not sign in.", "Codes last five minutes. Ask for a new one and scan it again.")
            }
        }
    }

    fun stopAsking() {
        asking?.cancel()
        asking = null
        server.close()
        phone = PhoneLink.Idle
    }

    private fun signInOffer(link: String) = PhoneOffer(
        heading = "Sign in to the headset",
        explanation = "Your wallet will ask whether to connect to ${config.appName}. " +
            "It can then ask you to prove what you hold. It cannot spend anything.",
        link = link,
        button = "Open my wallet",
    )

    /** Only when asked: a wallet app on the headset itself. */
    fun openWalletHere(): Boolean = wallet.openPairingOnHeadset()

    fun walletAppHere(): Boolean = runCatching {
        Intent(Intent.ACTION_VIEW, Uri.parse("wc:")).resolveActivity(context.packageManager) != null
    }.getOrDefault(false)

    // ── A wallet of the headset's own ───────────────────────────────────────────────────────

    fun makeWallet(onDone: () -> Unit) {
        if (making) return
        making = true
        trouble = null
        scope.launch {
            wallet.connectDeviceIdentity()
                .onSuccess { onDone() }
                .onFailure {
                    Timber.e(it, "a wallet could not be made")
                    trouble = "The headset could not store a new wallet. Restart it and try again."
                }
            making = false
        }
    }

    /**
     * Shows the twelve words, after the headset's own lock. They stay in memory for as long as they
     * are on show: not on the clipboard, not in the log, not on disk.
     */
    fun showWords() {
        trouble = null
        confirmOwner { confirmed ->
            if (confirmed) {
                scope.launch {
                    wallet.deviceRecoveryWords()
                        .onSuccess { words = it }
                        .onFailure { trouble = "The words could not be read. This wallet's key is no longer usable on this headset." }
                }
            } else {
                trouble = "The headset's lock was not opened, so the words stay hidden."
            }
        }
    }

    fun hideWords() {
        words = null
    }

    fun wordsWrittenDown() {
        hideWords()
        scope.launch { wallet.markDeviceBackupConfirmed() }
    }

    // ── Tokens arriving ─────────────────────────────────────────────────────────────────────

    /** Watches the active address for [groupKey]'s token until enough is there. */
    fun watchFor(groupKey: String) {
        val group = library.state.value.dao(groupKey) ?: return
        val owner = wallet.address.value ?: return
        if (deposit?.group?.key == groupKey && deposit?.owner == owner && watching?.isActive == true) return
        stopWatching()
        val chain = group.chain ?: return
        deposit = Deposit(group, owner, Words.required(group))
        watching = scope.launch {
            var misses = 0
            var offered: String? = null
            while (true) {
                val read = runCatching { tokens.read(chain, group.tokenAddress, owner) }
                    .getOrElse { if (it is CancellationException) throw it else null }
                val before = deposit ?: return@launch
                val held = read?.held
                if (read == null || held == null) {
                    misses++
                    deposit = before.copy(trouble = true)
                } else {
                    misses = 0
                    // A symbol or decimals once read are kept: the next answer may leave them out.
                    val known = read.copy(
                        decimals = read.decimals ?: before.reading?.decimals,
                        symbol = read.symbol ?: before.reading?.symbol,
                    )
                    deposit = before.copy(reading = known, trouble = false, arrived = held >= before.needed)
                }
                val now = deposit ?: return@launch
                if (now.arrived) {
                    server.close()
                    letIn(groupKey)
                    return@launch
                }
                if (offered != now.link) {
                    offered = now.link
                    withContext(Dispatchers.IO) { server.offer(tokenOffer(now)) }
                }
                delay(WAITS[misses.coerceAtMost(WAITS.lastIndex)])
            }
        }
    }

    fun stopWatching() {
        watching?.cancel()
        watching = null
        if (asking?.isActive != true) server.close()
        deposit = null
    }

    private fun tokenOffer(deposit: Deposit): PhoneOffer {
        val reading = deposit.reading
        val amount = reading?.decimals?.let { Words.amount(deposit.missing, it) }
        return PhoneOffer(
            heading = "Send unlock tokens",
            explanation = "This sends to the wallet on the headset. Check the network and the address before you confirm: " +
                "tokens sent on another network do not arrive.",
            link = deposit.link,
            button = "Open my wallet",
            facts = listOfNotNull(
                "Group" to deposit.group.name,
                amount?.let { "Amount" to listOfNotNull(it, reading?.symbol).joinToString(" ") },
                "Network" to (deposit.group.chain?.label ?: "Unknown"),
                "To" to deposit.owner,
                "Token" to deposit.group.tokenAddress,
            ),
        )
    }

    /**
     * The balance was just read, and it is enough. Says so to the library at once, instead of asking
     * the index for everything again: every film of the group opens on the wall the same moment.
     */
    private suspend fun letIn(groupKey: String) {
        val now = System.currentTimeMillis()
        val states = userData.getDaoStates()
        val known = states.any { it.daoKey == groupKey }
        userData.replaceDaoStates(
            if (known) {
                states.map { if (it.daoKey == groupKey) it.copy(membership = DaoStateEntity.MEMBER, checkedAtMs = now) else it }
            } else {
                states + DaoStateEntity(groupKey, DaoStateEntity.MEMBER, now, null, null)
            },
        )
    }

    // ── Several wallets ─────────────────────────────────────────────────────────────────────

    fun switchTo(identity: WalletIdentity, onDone: () -> Unit) {
        scope.launch {
            stopWatching()
            wallet.switchTo(identity.address)
                .onSuccess { onDone() }
                .onFailure { trouble = "That wallet is no longer on this headset." }
        }
    }

    /**
     * Takes a wallet off this headset with everything it brought: films, lists, history, keys, and for
     * a wallet that was made here, the wallet itself.
     */
    fun remove(identity: WalletIdentity, onDone: (somebodyLeft: Boolean) -> Unit) {
        if (removing) return
        removing = true
        trouble = null
        scope.launch {
            stopWatching()
            val report = cleanup.removeIdentity(identity.address)
            forgetTheatres(identity.address)
            removing = false
            if (!report.overallOk) {
                val failed = report.steps.filterNot { it.ok }.map { it.name }
                Timber.w("removing a wallet left something behind: %s", failed)
                trouble = "Some of it could not be removed. Uninstalling the app removes the rest."
            }
            onDone(wallet.identities.first().isNotEmpty())
        }
    }

    fun nameOf(identity: WalletIdentity): String = identity.label.ifBlank {
        if (isHere(identity)) "This headset's wallet" else "Phone wallet ${shortAddress(identity.address)}"
    }

    fun clearTrouble() {
        trouble = null
    }

    fun stop() {
        stopAsking()
        stopWatching()
        hideWords()
    }

    private companion object {
        /** Quick while someone is looking at it, slower each time the node does not answer. */
        val WAITS = longArrayOf(4_000L, 6_000L, 10_000L, 15_000L)
    }
}
