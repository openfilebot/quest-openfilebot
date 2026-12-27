package haven.mobile.core.wallet

import android.app.Application
import com.reown.android.Core
import com.reown.android.CoreClient
import com.reown.android.relay.ConnectionType
import com.reown.appkit.client.AppKit
import com.reown.appkit.client.Modal
import com.reown.appkit.presets.AppKitChainsPresets

/**
 * Single idempotent entry point for Reown (CoreClient + AppKit) initialization.
 *
 * The second caller is a no-op thanks to the [attempted] flag, so Reown can never be initialized
 * twice in one process: calling AppKit.initialize twice throws AlreadyInitializedException and
 * breaks the relay connection.
 *
 * Changed from upstream: upstream returns early when Google Play Services is missing. Quest has no
 * Play Services, so that check would keep every phone wallet out. Initialization is attempted
 * regardless, and anything it throws (including a [LinkageError], which is what the check was
 * there to avoid) is caught and reported instead.
 */
object ReownBootstrap {

    @Volatile
    private var attempted = false

    /** @return true when Reown is ready to use, false when it was skipped or failed. */
    fun initialize(
        projectId: String,
        application: Application,
        appName: String,
        appDescription: String,
        appIconUrl: String,
        redirectUrl: String,
        appUrl: String = "",
        log: (String) -> Unit = {},
        logError: (stage: String, e: Throwable) -> Unit = { _, _ -> },
    ): Boolean {
        if (projectId.isBlank() || projectId.startsWith("dummy-")) {
            log("INIT: projectId blank/dummy — phone wallets cannot connect until wallet.projectId is set")
            return false
        }
        if (attempted) return true
        synchronized(this) {
            if (attempted) return true
            attempted = true
            return try {
                val appMetaData = Core.Model.AppMetaData(
                    name = appName.ifBlank { WALLET_APP_NAME },
                    description = appDescription.ifBlank { WALLET_APP_DESCRIPTION },
                    // Wallets display this next to the name. `.invalid` is a reserved name that
                    // belongs to nobody; set `wallet.appUrl` once the project has a real page.
                    url = appUrl.ifBlank { "https://openfilebot.invalid" },
                    icons = listOfNotNull(appIconUrl.takeIf { it.isNotBlank() }),
                    redirect = redirectUrl.ifBlank { WALLET_REDIRECT_URL },
                    appLink = redirectUrl.ifBlank { WALLET_REDIRECT_URL }
                )
                CoreClient.initialize(
                    projectId = projectId,
                    connectionType = ConnectionType.AUTOMATIC,
                    application = application,
                    metaData = appMetaData
                ) { error -> logError("INIT: CoreClient initialize error", error.throwable) }
                log("INIT: CoreClient.initialize returned, calling AppKit.initialize")
                AppKit.initialize(
                    init = Modal.Params.Init(core = CoreClient),
                    onSuccess = { log("INIT: AppKit initialized OK (async onSuccess)") },
                    onError = { error -> logError("INIT: AppKit initialize error", error.throwable) }
                )
                AppKit.setChains(AppKitChainsPresets.ethChains.values.toList())
                log("INIT: setChains applied (${AppKitChainsPresets.ethChains.values.size} chains); Reown ready")
                true
            } catch (e: Exception) {
                // Reown may already be initialized by an earlier caller in this process
                if (e.message?.contains("already", ignoreCase = true) == true || e is IllegalStateException) {
                    log("INIT: Reown already-initialized path")
                    true
                } else {
                    attempted = false // allow a retry on the next connect attempt
                    logError("INIT: Reown init failed", e)
                    false
                }
            } catch (e: LinkageError) {
                // A class Reown needs is not on this device. Not retried: it will not appear.
                logError("INIT: Reown cannot run on this device", e)
                false
            }
        }
    }
}
