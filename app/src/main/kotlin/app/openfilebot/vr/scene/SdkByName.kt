package app.openfilebot.vr.scene

import com.meta.spatial.runtime.ButtonBits
import com.meta.spatial.runtime.StereoMode
import timber.log.Timber
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Parts of the Spatial SDK whose existence is documented but whose names no sample here shows.
 *
 * Calling a guessed name directly would stop the whole app from compiling, so they are looked up
 * while it runs. Each says in the log what it found; each does nothing when it finds nothing, and the
 * interface hides or explains the choice that needed it. Whoever builds this first should read those
 * lines and then replace each lookup with the real call.
 */
object SdkByName {
    private const val TAG = "SdkByName"

    // ── Thumbstick left and right ───────────────────────────────────────────────────────────

    /** The samples use `ButtonThumbRU`, `RD`, `LU` and `LD`; the other four follow the same pattern. */
    val stickLeft: Int by lazy { bits("ButtonThumbRL") or bits("ButtonThumbLL") }
    val stickRight: Int by lazy { bits("ButtonThumbRR") or bits("ButtonThumbLR") }

    private fun bits(name: String): Int {
        val owner = ButtonBits::class.java
        val value = runCatching { owner.getField(name).getInt(null) }
            .recoverCatching { owner.getDeclaredField(name).apply { isAccessible = true }.getInt(null) }
            .recoverCatching { owner.getMethod("get$name").invoke(owner.getField("INSTANCE").get(null)) as Int }
            .getOrNull()
        Timber.tag(TAG).i("ButtonBits.%s: %s", name, value ?: "not found, skipping with the stick is off for that hand")
        return value ?: 0
    }

    // ── One eye of a 3D film for both eyes ──────────────────────────────────────────────────

    /** Null when this SDK cannot show the left (or upper) half to both eyes. */
    val leftHalfOnly: StereoMode? by lazy { stereo("MonoLeft", "LeftOnly", "MonoLeftRight") }
    val upperHalfOnly: StereoMode? by lazy { stereo("MonoUp", "MonoTop", "UpOnly", "MonoUpDown") }

    private fun stereo(vararg names: String): StereoMode? {
        val all = StereoMode::class.java.enumConstants.orEmpty()
        val found = all.firstOrNull { mode -> names.any { it.equals(mode.toString(), ignoreCase = true) } }
        Timber.tag(TAG).i("StereoMode %s: %s (it has %s)", names.first(), found ?: "not found", all.joinToString())
        return found
    }

    // ── A panel whose picture a mesh can read ───────────────────────────────────────────────

    /**
     * [readable] settings as the options a hand-made panel is built from. PremiumMedia shows these settings,
     * but only ever hands them to a registration. SpatialVideo makes options from the direct ones and puts
     * film on a mesh with those, so [direct] is what is left when the readable ones cannot be had.
     */
    fun <T : Any> optionsOf(readable: Any, direct: T): T {
        val made = runCatching {
            direct.javaClass.cast(readable.javaClass.getMethod("toPanelConfigOptions").invoke(readable))
        }.getOrNull()
        Timber.tag(TAG).i("readable panel options: %s", if (made != null) "ready" else "not found, using the direct ones")
        return made ?: direct
    }

    // ── Display refresh rate ────────────────────────────────────────────────────────────────

    /** Asks the headset for a display rate. */
    class RateRequest(val name: String, private val target: Any, private val method: Method) {
        init {
            runCatching { method.isAccessible = true }
        }

        fun ask(hertz: Float): Boolean = runCatching {
            method.invoke(target, argumentFor(method.parameterTypes.single(), hertz))
            true
        }.onFailure { Timber.tag(TAG).w(it, "%s(%s) failed", name, hertz) }.getOrDefault(false)

        private fun argumentFor(type: Class<*>, hertz: Float): Any = when (type) {
            Int::class.javaPrimitiveType, Int::class.javaObjectType -> hertz.toInt()
            Double::class.javaPrimitiveType, Double::class.javaObjectType -> hertz.toDouble()
            else -> hertz
        }
    }

    /** Null when none of [owners] has a one-number method that sets a refresh rate. */
    fun rateRequest(vararg owners: Any?): RateRequest? {
        val numbers = setOf<Class<*>?>(
            Float::class.javaPrimitiveType, Float::class.javaObjectType,
            Int::class.javaPrimitiveType, Int::class.javaObjectType,
            Double::class.javaPrimitiveType, Double::class.javaObjectType,
        )
        for (owner in owners.filterNotNull()) {
            val named = owner.javaClass.methods.filter { it.name.contains("refreshrate", ignoreCase = true) }
            if (named.isNotEmpty()) {
                Timber.tag(TAG).i("%s has %s", owner.javaClass.simpleName, named.joinToString { it.name })
            }
            val setter = named
                .filter { it.parameterTypes.size == 1 && it.parameterTypes.single() in numbers }
                .filterNot { Modifier.isStatic(it.modifiers) }
                // An exact rate is what matching a film needs; a preference may be ignored.
                .minByOrNull { method ->
                    when {
                        method.name.contains("exact", ignoreCase = true) -> 0
                        method.name.contains("prefer", ignoreCase = true) -> 1
                        else -> 2
                    }
                }
            if (setter != null) return RateRequest(setter.name, owner, setter)
        }
        Timber.tag(TAG).i("no way to set the refresh rate was found; the headset decides")
        return null
    }

    /** The rates the headset offers, when it says. */
    fun rates(vararg owners: Any?): List<Float>? {
        for (owner in owners.filterNotNull()) {
            val getters = owner.javaClass.methods.filter {
                it.name.contains("refreshrates", ignoreCase = true) && it.parameterTypes.isEmpty()
            }
            for (getter in getters) {
                val answer = runCatching { getter.invoke(owner) }.getOrNull()
                val rates = when (answer) {
                    is FloatArray -> answer.toList()
                    is Array<*> -> answer.mapNotNull { (it as? Number)?.toFloat() }
                    is Collection<*> -> answer.mapNotNull { (it as? Number)?.toFloat() }
                    else -> emptyList()
                }.filter { it > 30f }
                if (rates.isNotEmpty()) return rates.distinct().sorted()
            }
        }
        return null
    }

    // ── A tap in the hand ───────────────────────────────────────────────────────────────────

    /** `applyHapticFeedback(hand, amplitude, nanoseconds, hertz)`, from Meta's guidance. */
    class Tap(private val target: Any, private val method: Method, private val left: Any, private val right: Any) {
        init {
            runCatching { method.isAccessible = true }
        }

        fun play(rightHand: Boolean, strength: Float, millis: Long, hertz: Float) {
            runCatching {
                method.invoke(target, if (rightHand) right else left, strength, millis * 1_000_000L, hertz)
            }.onFailure { Timber.tag(TAG).w(it, "haptics failed") }
        }
    }

    fun tap(owner: Any?): Tap? {
        val method = owner?.javaClass?.methods?.firstOrNull { it.name == "applyHapticFeedback" && it.parameterTypes.size == 4 }
        val hands = method?.parameterTypes?.first()?.enumConstants
        val left = hands?.firstOrNull { it.toString().equals("LEFT", ignoreCase = true) }
        val right = hands?.firstOrNull { it.toString().equals("RIGHT", ignoreCase = true) }
        val found = if (owner != null && method != null && left != null && right != null) Tap(owner, method, left, right) else null
        Timber.tag(TAG).i("haptics: %s", if (found == null) "not found" else "ready")
        return found
    }
}
