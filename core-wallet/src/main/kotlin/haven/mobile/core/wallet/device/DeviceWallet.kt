package haven.mobile.core.wallet.device

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import haven.mobile.core.domain.error.HavenError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.web3j.crypto.MnemonicUtils
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * This headset's own wallet, from haven-mobile. It signs only Haven unlock requests for its own
 * address and never sends transactions, so it needs no ETH and never opens a wallet app. Unlock
 * tokens must be held by its address.
 *
 * Two changes from haven-mobile. `signMessage` is gone: it existed for a chat feature this app does
 * not have, and a key with one use is easier to reason about than a key with two. [erase] is new,
 * so that removing the wallet from a headset really removes it.
 */
@Singleton
class DeviceWallet @Inject constructor(
    @ApplicationContext context: Context,
    private val vault: DeviceEntropyVault,
) {
    private val prefs = context.getSharedPreferences("device_wallet", Context.MODE_PRIVATE)
    private val lock = Mutex()

    private val _address = MutableStateFlow(prefs.getString(KEY_ADDRESS, null))
    val address: StateFlow<String?> = _address.asStateFlow()

    /** True when a device wallet already exists (never creates one). */
    fun hasWallet(): Boolean = vault.exists()

    /** Creates the device wallet if absent, and returns its address. Idempotent. */
    suspend fun ensureCreated(): String = withContext(Dispatchers.Default) {
        lock.withLock {
            if (!vault.exists()) {
                val entropy = ByteArray(WalletKeys.ENTROPY_BYTES).also { SecureRandom().nextBytes(it) }
                try {
                    vault.store(entropy)
                } finally {
                    entropy.fill(0)
                }
            }
            val derived = vault.withEntropy { WalletKeys.address(it) }
            if (derived != _address.value) {
                prefs.edit().putString(KEY_ADDRESS, derived).apply()
                _address.value = derived
            }
            derived
        }
    }

    suspend fun signTypedDataV4(json: String, chainId: Long): Result<String> =
        withContext(Dispatchers.Default) {
            runCatching {
                // Never creates a wallet as a side effect: a signature from a brand new address
                // could not unlock anything anyway.
                val signer = address.value ?: throw HavenError.SigningFailed("There is no wallet on this headset.")
                runCatching { HavenTypedDataPolicy.check(json, chainId, signer) }
                    .getOrElse { throw HavenError.SigningFailed("This headset only signs unlock requests.", it) }
                vault.withEntropy { entropy -> WalletKeys.withKeyPair(entropy) { WalletKeys.signTypedData(json, it) } }
            }
        }

    /**
     * The 12 recovery words. Callers must have confirmed the screen lock first (when the headset has
     * one) and must keep the result off the clipboard and out of logs.
     */
    suspend fun recoveryWords(): List<String> = withContext(Dispatchers.Default) {
        vault.withEntropy { entropy ->
            WalletKeys.words(entropy).also { check(MnemonicUtils.validateMnemonic(it.joinToString(" "))) }
        }
    }

    /** Deletes the key. Whatever the address holds is then reachable only with the 12 words. */
    suspend fun erase() = withContext(Dispatchers.IO) {
        lock.withLock {
            vault.erase()
            prefs.edit().remove(KEY_ADDRESS).apply()
            _address.value = null
        }
    }

    private companion object {
        const val KEY_ADDRESS = "address"
    }
}
