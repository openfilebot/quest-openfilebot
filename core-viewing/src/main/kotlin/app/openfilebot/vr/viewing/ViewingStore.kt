package app.openfilebot.vr.viewing

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import haven.mobile.core.security.IdentityStore
import haven.mobile.core.wallet.WalletSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Per-film memory for the active wallet: one small file each, on this headset only, removed with the
 * wallet. Everything is held in memory, so reading is instant and a write is the whole file.
 */
@Singleton
class ViewingStore @Inject constructor(
    @ApplicationContext private val context: Context,
    walletSession: WalletSession,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _films = MutableStateFlow<Map<String, FilmMemory>>(emptyMap())
    val films: StateFlow<Map<String, FilmMemory>> = _films.asStateFlow()

    @Volatile
    private var owner: String? = null
    private var saving: Job? = null

    init {
        scope.launch {
            walletSession.address
                .map { it?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }
                .distinctUntilChanged()
                .collect { address ->
                    owner?.let { previous -> write(previous, _films.value) }
                    owner = null
                    _films.value = address?.let(::read).orEmpty()
                    owner = address
                }
        }
    }

    fun of(recordKey: String): FilmMemory? = _films.value[recordKey]

    fun update(recordKey: String, change: (FilmMemory) -> FilmMemory) {
        if (owner == null) return
        _films.update { films ->
            val changed = change(films[recordKey] ?: FilmMemory()).copy(updatedAtMs = System.currentTimeMillis())
            films + (recordKey to changed)
        }
        saveSoon()
    }

    /** Writes now, for the moments the process may not get another turn. */
    fun saveNow() {
        val address = owner ?: return
        saving?.cancel()
        scope.launch { write(address, _films.value) }
    }

    suspend fun wipe(walletAddress: String) = withContext(Dispatchers.IO) {
        val address = walletAddress.trim().lowercase()
        if (owner == address) {
            saving?.cancel()
            owner = null
            _films.value = emptyMap()
        }
        fileFor(address).delete()
        Unit
    }

    private fun saveSoon() {
        val address = owner ?: return
        saving?.cancel()
        saving = scope.launch {
            delay(SAVE_AFTER_MS)
            write(address, _films.value)
        }
    }

    private fun read(address: String): Map<String, FilmMemory> = runCatching {
        fileFor(address).takeIf { it.isFile }?.readText()?.let(FilmMemoryCodec::decode)
    }.onFailure { Timber.w(it, "Viewing memory could not be read") }.getOrNull().orEmpty()

    @Synchronized
    private fun write(address: String, films: Map<String, FilmMemory>) {
        runCatching {
            val file = fileFor(address)
            file.parentFile?.mkdirs()
            val partial = File(file.parentFile, "${file.name}.part")
            partial.writeText(FilmMemoryCodec.encode(films))
            check(partial.renameTo(file)) { "could not move the file into place" }
        }.onFailure { Timber.w(it, "Viewing memory could not be saved") }
    }

    private fun fileFor(address: String): File {
        val safe = address.filter { it.isLetterOrDigit() }.take(80)
        return File(File(context.noBackupFilesDir, "viewing"), "$safe.json")
    }

    private companion object {
        const val SAVE_AFTER_MS = 1_000L
    }
}

/** Choices for every film. Kept apart from any wallet: they belong to the person, not the key. */
@Singleton
class ViewingPrefsStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("viewing", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(ViewingPrefsCodec.decode(prefs.getString(KEY, null)))
    val state: StateFlow<ViewingPrefs> = _state.asStateFlow()

    val value: ViewingPrefs get() = _state.value

    fun update(change: (ViewingPrefs) -> ViewingPrefs) {
        _state.update(change)
        prefs.edit().putString(KEY, ViewingPrefsCodec.encode(_state.value)).apply()
    }

    private companion object {
        const val KEY = "prefs"
    }
}

/** What someone watched and how goes when their wallet is removed, not each time it disconnects. */
@Singleton
class ViewingIdentityStore @Inject constructor(private val store: ViewingStore) : IdentityStore {
    override val name: String = "viewing_memory"
    override val wipeOnDisconnect: Boolean = false
    override suspend fun wipe(walletAddress: String) = store.wipe(walletAddress)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ViewingDiModule {
    @Binds
    @IntoSet
    abstract fun bindViewingIdentityStore(impl: ViewingIdentityStore): IdentityStore
}
