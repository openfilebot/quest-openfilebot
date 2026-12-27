package app.openfilebot.vr

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import haven.mobile.core.wallet.WalletSession
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class VrApp : Application() {

    /**
     * Injected here, not first by the activity, so that the stored wallet is already being read
     * while the scene loads: whoever has signed in before never sees the sign-in card.
     */
    @Inject
    lateinit var walletSession: WalletSession

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        CrashNote.install(this)
        Timber.i("started, wallet by %s", walletSession.javaClass.simpleName)
    }
}
