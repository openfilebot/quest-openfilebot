package app.openfilebot.vr

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import app.openfilebot.vr.handoff.HandoffServer
import app.openfilebot.vr.model.Account
import app.openfilebot.vr.model.Commands
import app.openfilebot.vr.model.Theatres
import app.openfilebot.vr.model.TokenReader
import app.openfilebot.vr.model.VrState
import app.openfilebot.vr.scene.FrameSystem
import app.openfilebot.vr.scene.PaneRig
import app.openfilebot.vr.scene.Theater
import app.openfilebot.vr.ui.App
import app.openfilebot.vr.ui.PaneContent
import app.openfilebot.vr.watch.Reach
import app.openfilebot.vr.watch.WatchSession
import com.meta.spatial.animation.PanelAnimationFeature
import com.meta.spatial.compose.ComposeFeature
import com.meta.spatial.core.SpatialFeature
import com.meta.spatial.runtime.SessionState
import com.meta.spatial.spatialaudio.SpatialAudioFeature
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.PanelRegistration
import com.meta.spatial.vr.LocomotionSystem
import com.meta.spatial.vr.VRFeature
import com.reown.appkit.client.AppKit
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The app's one activity, and the only place the headset's own events come in: the scene is ready, the
 * system menu opened, the headset came off. What they mean is decided elsewhere.
 */
class TheaterActivity : AppSystemActivity() {

    /** One thing going wrong in the background is a line in the log, not the end of somebody's film. */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> Timber.e(e, "something in the background failed") },
    )
    private val spatialAudio = SpatialAudioFeature()

    /** Lazy because the SDK asks for the panels from inside `super.onCreate`. */
    private val app: App by lazy { build() }
    private val rig = PaneRig { systemManager }
    private var theater: Theater? = null
    private var ownerAnswer: ((Boolean) -> Unit)? = null

    private fun build(): App {
        val parts = Parts.of(this)
        val reach = Reach(applicationContext)
        val state = VrState()
        val session = WatchSession(
            scope, parts.player(), parts.host(), parts.status(), parts.stager(), parts.artwork(), parts.films(), parts.prefs(),
            parts.wallet(), parts.library(), reach,
        )
        val theatres = Theatres(
            scope, applicationContext, parts.wallet().address, parts.settings().enabledChains, parts.endpoints(),
        )
        val account = Account(
            scope, applicationContext, parts.wallet(), parts.walletConfig(), parts.library(), parts.userData(), parts.cleanup(),
            TokenReader(parts.endpoints()), HandoffServer(), theatres::forget, ::confirmOwner,
        )
        val commands = Commands(
            scope, state, session, account, parts.wallet(), parts.library(), parts.userData(), parts.refresh(), parts.downloads(),
            parts.settings(), parts.prefs(),
        )
        return App(parts, state, session, account, commands, reach, theatres)
    }

    override fun registerFeatures(): List<SpatialFeature> =
        listOf(VRFeature(this), ComposeFeature(), PanelAnimationFeature(), spatialAudio)

    override fun registerPanels(): List<PanelRegistration> = rig.registrations { pane -> PaneContent(app, pane) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // You sit still here. The stick belongs to the film.
        systemManager.unregisterSystem<LocomotionSystem>()
        systemManager.registerSystem(FrameSystem { theater?.frame() })
        app.reach.start()
        app.theatres.start()
        app.session.start()
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            val cache = Parts.of(this).playbackCache()
            scope.launch {
                kotlinx.coroutines.flow.combine(
                    cache.needsLanPermission,
                    androidx.compose.runtime.snapshotFlow { app.session.open },
                ) { needsLan, open -> needsLan && open }.collect { needed ->
                    if (!needed) return@collect
                    val history = getSharedPreferences("playback-permissions", 0)
                    if (history.getBoolean("lan-requested", false)) return@collect
                    history.edit().putBoolean("lan-requested", true).apply()
                    requestPermissions(arrayOf(android.Manifest.permission.ACCESS_LOCAL_NETWORK), 7317)
                }
            }
        }
        app.commands.begin(lastCrash = CrashNote.read(this))
        passOn(intent)
    }

    override fun onSceneReady() {
        super.onSceneReady()
        theater = Theater(this, app, rig, scope, spatialAudio, spatial).also { it.open() }
    }

    // ── What comes between a viewer and a film ──────────────────────────────────────────────

    /**
     * The Meta button. Unlike `onPause`, this comes at once and also when the menu is only laid over
     * the app, which is exactly when a film should wait.
     */
    override fun onSessionStateChanged(state: SessionState) {
        super.onSessionStateChanged(state)
        when (state) {
            SessionState.VISIBLE -> {
                theater?.focused = false
                app.session.interrupt(BEHIND_THE_MENU)
            }
            SessionState.FOCUSED -> {
                theater?.focused = true
                app.session.carryOn(BEHIND_THE_MENU)
            }
            else -> Unit
        }
    }

    override fun onHMDUnmounted() {
        super.onHMDUnmounted()
        app.session.interrupt(TAKEN_OFF)
        // Whoever puts it on next may be somebody else.
        app.account.hideWords()
    }

    override fun onHMDMounted() {
        super.onHMDMounted()
        app.session.carryOn(TAKEN_OFF)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7317) Parts.of(this).playbackCache().refreshLanPermission()
    }

    override fun onVRPause() {
        super.onVRPause()
        app.session.interrupt(IN_THE_BACKGROUND)
    }

    override fun onVRReady() {
        super.onVRReady()
        Parts.of(this).playbackCache().refreshLanPermission()
        app.session.carryOn(IN_THE_BACKGROUND)
    }

    /** The headset's own re-centre (a long press on the Meta button) means the same as ours. */
    override fun onRecenter(isUserInitiated: Boolean) {
        super.onRecenter(isUserInitiated)
        app.commands.recentre()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        theater?.onKeyEvent(event)
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        theater?.onMotionEvent(event)
        return super.dispatchGenericMotionEvent(event)
    }

    // ── A wallet handing control back ───────────────────────────────────────────────────────

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        passOn(intent)
    }

    /**
     * The only link this activity takes is a wallet's way back, and it is passed on only when it is a
     * WalletConnect envelope. The link carries no command, and nothing in it is trusted.
     */
    private fun passOn(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "openfilebot-vr" || data.host != "connect") return
        val link = data.toString()
        if ("wc_ev" !in link && "wc:" !in link) return
        runCatching {
            AppKit.handleDeepLink(link) { error -> Timber.w(error.throwable, "a wallet's way back was not accepted") }
        }.onFailure { Timber.w(it, "a wallet's way back was ignored: wallets are not set up") }
    }

    // ── The headset's own lock ──────────────────────────────────────────────────────────────

    /** Before the twelve words are shown. A headset with no lock has nothing to ask for. */
    private fun confirmOwner(answer: (Boolean) -> Unit) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard == null || !keyguard.isDeviceSecure) return answer(true)
        @Suppress("DEPRECATION")
        val question = keyguard.createConfirmDeviceCredentialIntent("The twelve words", "Unlock to see this wallet’s recovery words")
        if (question == null) return answer(true)
        ownerAnswer = answer
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(question, OWNER_REQUEST) }.onFailure {
            Timber.w(it, "the headset's lock could not be shown")
            ownerAnswer = null
            answer(false)
        }
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != OWNER_REQUEST) return
        ownerAnswer?.invoke(resultCode == Activity.RESULT_OK)
        ownerAnswer = null
    }

    override fun onSpatialShutdown() {
        app.session.stop()
        app.account.stop()
        app.reach.stop()
        theater?.close()
        theater = null
        scope.cancel()
        super.onSpatialShutdown()
    }

    private companion object {
        const val BEHIND_THE_MENU = "menu"
        const val TAKEN_OFF = "off"
        const val IN_THE_BACKGROUND = "background"
        const val OWNER_REQUEST = 4680
    }
}
