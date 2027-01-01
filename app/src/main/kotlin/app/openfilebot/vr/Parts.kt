package app.openfilebot.vr

import android.content.Context
import app.ipfsmedia.core.library.LibraryRepository
import app.ipfsmedia.core.player.ArtworkStore
import app.ipfsmedia.core.player.Downloads
import app.ipfsmedia.core.player.MediaStager
import app.ipfsmedia.core.player.PlaybackHost
import app.ipfsmedia.core.player.PlaybackStatus
import app.ipfsmedia.core.player.PlayerConnection
import app.ipfsmedia.core.social.RefreshCoordinator
import app.ipfsmedia.core.userdata.UserDataRepository
import app.openfilebot.vr.viewing.ViewingPrefsStore
import app.openfilebot.vr.viewing.ViewingStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import haven.mobile.core.cache.mirror.SettingsRepository
import haven.mobile.core.collections.EvmEndpoints
import haven.mobile.core.security.SecurityCleanup
import haven.mobile.core.wallet.WalletConfig
import haven.mobile.core.wallet.WalletSession

/**
 * Everything the immersive activity needs from the object graph. It is asked for, not injected:
 * `AppSystemActivity` is not a `ComponentActivity`, and that is the only kind Hilt can inject.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface Parts {
    fun playbackCache(): haven.mobile.core.cache.HavenCacheImpl
    fun wallet(): WalletSession
    fun walletConfig(): WalletConfig
    fun library(): LibraryRepository
    fun userData(): UserDataRepository
    fun refresh(): RefreshCoordinator
    fun player(): PlayerConnection
    fun host(): PlaybackHost
    fun status(): PlaybackStatus
    fun stager(): MediaStager
    fun downloads(): Downloads
    fun artwork(): ArtworkStore
    fun settings(): SettingsRepository
    fun cleanup(): SecurityCleanup
    fun endpoints(): EvmEndpoints
    fun films(): ViewingStore
    fun prefs(): ViewingPrefsStore

    companion object {
        fun of(context: Context): Parts = EntryPointAccessors.fromApplication(context.applicationContext, Parts::class.java)
    }
}
