package haven.mobile.core.wallet

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Return link a wallet uses to hand control back. Must match the manifest's intent filter. */
const val WALLET_REDIRECT_URL = "openfilebot-vr://connect"
const val WALLET_APP_NAME = "OpenFileBot VR"
const val WALLET_APP_DESCRIPTION = "A personal cinema for films your tokens unlock"

@Module
@InstallIn(SingletonComponent::class)
abstract class WalletDiModule {
    @Binds
    @Singleton
    abstract fun bindWalletSession(impl: WalletSessionImpl): WalletSession
}

@Module
@InstallIn(SingletonComponent::class)
object WalletDataStoreModule {
    @Provides
    @Singleton
    fun provideWalletDataStore(@ApplicationContext context: Context): WalletDataStore = WalletDataStore(context)

    /**
     * The WalletConnect project id comes from `wallet.projectId` in `local.properties` (in CI, the
     * `WALLET_PROJECT_ID` secret) and is never written into the source. Blank means a phone wallet
     * cannot connect, and the sign-in card says so; the wallet made on the headset still works.
     */
    @Provides
    @Singleton
    fun provideWalletConfig(): WalletConfig = WalletConfig(
        projectId = BuildConfig.WALLET_PROJECT_ID.trim(),
        appName = WALLET_APP_NAME,
        appDescription = WALLET_APP_DESCRIPTION,
        appIconUrl = "",
        redirectUrl = WALLET_REDIRECT_URL,
        appUrl = BuildConfig.WALLET_APP_URL.trim(),
    )
}
