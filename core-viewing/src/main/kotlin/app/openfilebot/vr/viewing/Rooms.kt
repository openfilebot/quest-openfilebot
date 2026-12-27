package app.openfilebot.vr.viewing

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A place to watch in, in the screen's own axes: the middle of the screen is the origin, the seats
 * are towards -z, +z is behind the screen. Metres.
 *
 * The room is built around the screen and then moved so that your seat is where you are. That is why
 * changing seats moves you and not the screen.
 */
data class Hall(
    val screen: Size2,
    val width: Float,
    /** Floor to ceiling clearance above the top of the screen. */
    val above: Float,
    val depth: Float,
    /** The floor's height at the foot of the screen, and where it starts to climb. */
    val floorFront: Float,
    val rakeFrom: Float,
    /** Metres up for each metre back. */
    val rake: Float,
    val firstRow: Float,
    val rowStep: Float,
) {
    fun floorAt(distance: Float): Float = floorFront + rake * max(0f, distance - rakeFrom)

    /** Where a seated viewer's eyes are, [distance] from the screen. */
    fun eyeAt(distance: Float): Float = floorAt(distance) + EYES_ABOVE_FLOOR

    val top: Float get() = screen.height / 2f + above

    val rows: List<Float>
        get() = generateSequence(firstRow) { it + rowStep }.takeWhile { it < depth - 1.6f }.toList()

    companion object {
        const val EYES_ABOVE_FLOOR = 1.15f

        val CINEMA = Hall(
            screen = Size2(14f, 7.875f), width = 21f, above = 2.1f, depth = 21.5f,
            floorFront = -4.95f, rakeFrom = 4f, rake = 0.316f, firstRow = 5.2f, rowStep = 1.15f,
        )
        val GRAND = Hall(
            screen = Size2(21f, 11.8125f), width = 31f, above = 3.4f, depth = 32f,
            floorFront = -7.1f, rakeFrom = 5f, rake = 0.36f, firstRow = 7f, rowStep = 1.2f,
        )

        /** No walls and no seats: only the ground, which falls away towards the screen. */
        val MOON = Hall(
            screen = Size2(24f, 13.5f), width = 0f, above = 0f, depth = 0f,
            floorFront = -7.4f, rakeFrom = 0f, rake = 0.195f, firstRow = 0f, rowStep = 1f,
        )

        fun of(scene: SceneKind): Hall? = when (scene) {
            SceneKind.CINEMA -> CINEMA
            SceneKind.GRAND -> GRAND
            SceneKind.MOON -> MOON
            SceneKind.VOID -> null
        }
    }
}

class MeshPlan(val positions: FloatArray, val normals: FloatArray, val uvs: FloatArray, val indices: IntArray) {
    val vertexCount: Int get() = positions.size / 3
}

/** How bright each spot of a surface is against its brightest, row by row from v = 0. Linear light. */
class LightMap(val width: Int, val height: Int, val values: FloatArray)

/**
 * One surface of a room, with its light worked out.
 *
 * @property film how much of each third of the screen reaches its brightest spot.
 * @property house how much house light does.
 */
class Patch(val name: String, val mesh: MeshPlan, val map: LightMap, val film: FloatArray, val house: Float) {
    /** Seats: how far from the screen this row is, so the rows around the viewer can be left out. */
    var row: Float? = null
}

/**
 * Builds rooms from numbers: no models, no textures, nothing to load. Slow enough (some tenths of a
 * second) that it belongs off the main thread, and only the first time a room is entered.
 */
object Rooms {

    fun build(scene: SceneKind): List<Patch> = when (scene) {
        SceneKind.CINEMA -> hall(Hall.CINEMA)
        SceneKind.GRAND -> hall(Hall.GRAND)
        SceneKind.MOON -> moon(Hall.MOON)
        SceneKind.VOID -> emptyList()
    }

    private fun hall(hall: Hall): List<Patch> {
        val screen = LightScreen(Vec3.ZERO, hall.screen.width, hall.screen.height)
        val half = hall.width / 2f
        val foot = hall.floorFront
        val back = -hall.depth
        val backFloor = hall.floorAt(hall.depth)
        val coves = listOf(-half + 0.15f, half - 0.15f)

        /** Two long lamps where the walls meet the ceiling, hidden behind a lip. */
        fun cove(p: Vec3): Float = coves.maxOf { x ->
            val dx = p.x - x
            val dy = p.y - (hall.top - 0.35f)
            1f / (1f + (dx * dx + dy * dy) / 1.1f)
        }

        /** Small lamps low on both aisles. */
        fun aisles(p: Vec3): Float = listOf(-half + 1.1f, half - 1.1f).maxOf { x ->
            val dx = p.x - x
            1f / (1f + dx * dx / 0.35f)
        } * 0.55f

        val patches = mutableListOf<Patch>()

        // The ceiling in three strips, so that a film that is red on the left lights it red on the left.
        val strip = hall.width / 3f
        for (i in 0 until 3) {
            patches += sheet(
                name = "ceiling$i",
                corner = Vec3(-half + strip * i, hall.top, 0.3f),
                across = Vec3(strip, 0f, 0f),
                along = Vec3(0f, 0f, back - 0.3f),
                normal = Vec3(0f, -1f, 0f),
                columns = 48, rows = 144,
                paint = { p -> coffer(p.x / 1.75f) * coffer(p.z / 1.75f) },
                lamps = ::cove,
                screen = screen,
            )
        }

        for ((side, x) in listOf("left" to -half, "right" to half)) {
            // Straight down past the lowest floor; the floor climbs in front of it and hides the rest.
            patches += sheet(
                name = "wall-$side",
                corner = Vec3(x, hall.top, 0.3f),
                across = Vec3(0f, 0f, back - 0.3f),
                along = Vec3(0f, foot - 0.3f - hall.top, 0f),
                normal = Vec3(if (x < 0f) 1f else -1f, 0f, 0f),
                columns = 144, rows = 64,
                paint = { p -> pleat(p.z) },
                lamps = ::cove,
                screen = screen,
            )
        }

        patches += sheet(
            name = "floor",
            corner = Vec3(-half, foot, 0.3f),
            across = Vec3(hall.width, 0f, 0f),
            along = Vec3(0f, 0f, back - 0.3f),
            normal = Vec3.UP,
            columns = 96, rows = 144,
            paint = { 0.5f },
            lamps = ::aisles,
            screen = screen,
            heightAt = { p -> hall.floorAt(-p.z) },
        )
        patches += sheet(
            name = "back",
            corner = Vec3(-half, hall.top, back),
            across = Vec3(hall.width, 0f, 0f),
            along = Vec3(0f, backFloor - 0.3f - hall.top, 0f),
            normal = Vec3.FORWARD,
            columns = 64, rows = 32,
            paint = { p -> pleat(p.x) },
            lamps = ::cove,
            screen = screen,
        )
        patches += front(hall, ::cove)
        patches += board(hall.screen)
        patches += lamps("coves", coves.map { x -> Lamp(Vec3(x, hall.top - 0.42f, 0f), Vec3(0f, 0f, back), Vec3(0f, 0.05f, 0f)) })
        patches += lamps(
            "steps",
            hall.rows.flatMap { d ->
                listOf(-half + 0.9f, half - 1.3f).map { x ->
                    Lamp(Vec3(x, hall.floorAt(d) + 0.05f, -d + 0.42f), Vec3(0.4f, 0f, 0f), Vec3(0f, 0.035f, 0f))
                }
            },
        )
        hall.rows.forEach { d -> patches += seats(hall, d, screen) }
        return patches
    }

    // ── Surfaces ────────────────────────────────────────────────────────────────────────────

    /**
     * A flat sheet with its light painted on. [across] is u and [along] is v; [heightAt] bends it to
     * follow the floor.
     */
    private fun sheet(
        name: String,
        corner: Vec3,
        across: Vec3,
        along: Vec3,
        normal: Vec3,
        columns: Int,
        rows: Int,
        paint: (Vec3) -> Float,
        lamps: (Vec3) -> Float,
        screen: LightScreen,
        heightAt: ((Vec3) -> Float)? = null,
    ): Patch {
        fun point(u: Float, v: Float): Vec3 {
            val p = corner + across * u + along * v
            return if (heightAt != null) p.copy(y = heightAt(p)) else p
        }

        val film = FloatArray(columns * rows)
        val house = FloatArray(columns * rows)
        val shares = FloatArray(RoomLight.ZONES)
        for (j in 0 until rows) for (i in 0 until columns) {
            val p = point((i + 0.5f) / columns, (j + 0.5f) / rows)
            val painted = paint(p)
            val zones = RoomLight.fromScreen(p, normal, screen)
            var total = 0f
            for (z in zones.indices) {
                shares[z] += zones[z]
                total += zones[z]
            }
            film[j * columns + i] = total * painted
            house[j * columns + i] = lamps(p) * painted
        }
        return lit(name, grid(::point, normal, GRID, GRID), columns, rows, film, house, shares)
    }

    /** Puts the two kinds of light in one map. They are rarely on together, so sharing it costs little. */
    private fun lit(
        name: String,
        mesh: MeshPlan,
        columns: Int,
        rows: Int,
        film: FloatArray,
        house: FloatArray,
        shares: FloatArray,
    ): Patch {
        val filmPeak = film.max().coerceAtLeast(1e-6f)
        val housePeak = house.max().coerceAtLeast(1e-6f)
        val values = FloatArray(columns * rows) { k ->
            (FILM_IN_MAP * film[k] / filmPeak + (1f - FILM_IN_MAP) * house[k] / housePeak).coerceIn(0f, 1f)
        }
        val sum = shares.sum().coerceAtLeast(1e-6f)
        return Patch(
            name = name,
            mesh = mesh,
            map = LightMap(columns, rows, values),
            film = FloatArray(RoomLight.ZONES) { shares[it] / sum * filmPeak },
            house = housePeak * HOUSE_ON_WALLS,
        )
    }

    /** The wall the screen hangs on. The screen cannot light it: they face the same way. */
    private fun front(hall: Hall, lamps: (Vec3) -> Float): Patch {
        val half = hall.width / 2f
        val columns = 64
        val rows = 40
        fun point(u: Float, v: Float) = Vec3(-half + hall.width * u, hall.top + (hall.floorFront - 0.3f - hall.top) * v, 0.3f)
        val house = FloatArray(columns * rows)
        val film = FloatArray(columns * rows)
        for (j in 0 until rows) for (i in 0 until columns) {
            val p = point((i + 0.5f) / columns, (j + 0.5f) / rows)
            // Curtains, and only what the rest of the room throws back.
            val folds = 0.7f + 0.3f * sin(p.x * 9f)
            house[j * columns + i] = lamps(p) * folds
            film[j * columns + i] = 0.012f * folds
        }
        return lit("front", grid(::point, Vec3(0f, 0f, -1f), 2, 2), columns, rows, film, house, floatArrayOf(1f, 1f, 1f))
    }

    /** What is left of the screen when a film is another shape: black, and it stays black. */
    private fun board(screen: Size2): Patch {
        fun point(u: Float, v: Float) = Vec3(screen.width * (u - 0.5f), screen.height * (0.5f - v), 0.04f)
        return Patch(
            "board", grid(::point, Vec3(0f, 0f, -1f), 1, 1), LightMap(1, 1, floatArrayOf(0f)),
            film = FloatArray(RoomLight.ZONES), house = 0f,
        )
    }

    private class Lamp(val corner: Vec3, val along: Vec3, val up: Vec3)

    /** Things that shine by themselves with the house lights. */
    private fun lamps(name: String, lamps: List<Lamp>): Patch {
        val quads = lamps.map { lamp -> quad(lamp.corner, lamp.along, lamp.up, Vec3(0f, 0f, -1f), 0.5f, 0.5f) }
        return Patch(name, join(quads), LightMap(1, 1, floatArrayOf(1f)), film = floatArrayOf(0.01f, 0.01f, 0.01f), house = 1f)
    }

    /**
     * One row of seat backs, seen from behind: a silhouette with light along its top edge. The map is
     * two cells: the edge, which the screen lights, and the back, which it cannot.
     */
    private fun seats(hall: Hall, distance: Float, screen: LightScreen): Patch {
        val ground = hall.floorAt(distance)
        val pitch = 0.64f
        val aisle = 1.7f
        val usable = hall.width - 2f * aisle
        val count = floor(usable / pitch).toInt()
        val left = -count * pitch / 2f
        val quads = ArrayList<MeshPlan>(count * 4)
        val z = -distance
        for (i in 0 until count) {
            val x0 = left + i * pitch + 0.03f
            val x1 = left + (i + 1) * pitch - 0.03f
            val bottom = ground + 0.18f
            val shoulder = ground + 0.86f
            val crown = ground + 0.97f
            val inset = 0.09f
            // The back, then the narrower crown that makes it a seat and not a plank.
            quads += quad(Vec3(x0, bottom, z), Vec3(x1 - x0, 0f, 0f), Vec3(0f, shoulder - bottom, 0f), Vec3(0f, 0f, -1f), 0.5f, BACK_V)
            quads += quad(Vec3(x0 + inset, shoulder, z), Vec3(x1 - x0 - 2 * inset, 0f, 0f), Vec3(0f, crown - shoulder, 0f), Vec3(0f, 0f, -1f), 0.5f, BACK_V)
            // The upper edge, tipped towards the screen so it catches the light.
            quads += quad(Vec3(x0 + inset, crown, z), Vec3(x1 - x0 - 2 * inset, 0f, 0f), Vec3(0f, 0.02f, 0.13f), Vec3.UP, 0.5f, EDGE_V)
            quads += quad(Vec3(x0, shoulder, z), Vec3(inset, 0f, 0f), Vec3(0f, 0.018f, 0.11f), Vec3.UP, 0.5f, EDGE_V)
            quads += quad(Vec3(x1 - inset, shoulder, z), Vec3(inset, 0f, 0f), Vec3(0f, 0.018f, 0.11f), Vec3.UP, 0.5f, EDGE_V)
        }
        val zones = RoomLight.fromScreen(Vec3(0f, ground + 0.97f, z), Vec3(0f, 0.8f, 0.6f), screen)
        return Patch(
            name = "row",
            mesh = join(quads),
            map = LightMap(1, 2, floatArrayOf(1f, 0.07f)),
            film = FloatArray(RoomLight.ZONES) { zones[it] * 0.9f },
            house = 0.16f,
        ).also { it.row = distance }
    }

    private fun moon(hall: Hall): List<Patch> {
        val screen = LightScreen(Vec3.ZERO, hall.screen.width, hall.screen.height)
        val reach = 140f
        val columns = 160
        val rows = 160

        /** Square steps close by, long ones far away: detail where you can see it. */
        fun point(u: Float, v: Float): Vec3 {
            val a = 2f * u - 1f
            val b = 2f * v - 1f
            val x = reach * a * abs(a).pow(1.2f)
            val z = -24f + reach * b * abs(b).pow(1.2f)
            val slope = hall.floorAt(-z).coerceAtMost(hall.floorAt(27f))
            val fromYou = sqrt(x * x + (z + 24f) * (z + 24f))
            // Level where you stand; hills begin further out.
            val hills = Noise.rolling(x / 17f, z / 17f) * 2.6f * ((fromYou - 7f) / 30f).coerceIn(0f, 1f)
            return Vec3(x, slope + hills, z)
        }

        val film = FloatArray(columns * rows)
        val house = FloatArray(columns * rows)
        val shares = FloatArray(RoomLight.ZONES)
        val sun = Vec3(-0.55f, 0.42f, -0.72f).normalized()
        val step = 0.6f / columns
        for (j in 0 until rows) for (i in 0 until columns) {
            val u = (i + 0.5f) / columns
            val v = (j + 0.5f) / rows
            val p = point(u, v)
            val normal = ((point(u, v + step) - point(u, v - step)) cross (point(u + step, v) - point(u - step, v)))
                .normalized(Vec3.UP).let { if (it.y < 0f) -it else it }
            val dust = 0.62f + 0.38f * Noise.rolling(p.x / 1.9f + 40f, p.z / 1.9f)
            val zones = RoomLight.fromScreen(p, normal, screen)
            var total = 0f
            for (z in zones.indices) {
                shares[z] += zones[z]
                total += zones[z]
            }
            film[j * columns + i] = total * dust
            // Low sun from behind you: long soft shading, and it fades into the horizon.
            val away = (1f - (p.length / reach)).coerceIn(0.08f, 1f)
            house[j * columns + i] = max(0.05f, normal dot sun) * dust * away
        }
        val ground = lit("ground", grid(::point, Vec3.UP, 72, 72), columns, rows, film, house, shares)
        return listOf(
            Patch(ground.name, ground.mesh, ground.map, ground.film, house = 0.34f),
            board(hall.screen),
        )
    }

    // ── Paint ───────────────────────────────────────────────────────────────────────────────

    /** The dark joint between two ceiling panels. */
    private fun coffer(x: Float): Float {
        val f = x - floor(x)
        val edge = min(f, 1f - f)
        return if (edge < 0.05f) 0.35f + edge * 9f else 1f - 0.12f * (0.5f - edge)
    }

    /** Fabric-covered panels: a soft shadow at each seam, wide enough not to alias across lightmap cells. */
    private fun pleat(x: Float): Float {
        val f = x / 1.15f - floor(x / 1.15f)
        val edge = min(f, 1f - f)
        return if (edge < 0.12f) 0.52f + edge * 3.5f else 0.94f + 0.06f * f
    }

    // ── Meshes ──────────────────────────────────────────────────────────────────────────────

    private fun grid(point: (Float, Float) -> Vec3, normal: Vec3, columns: Int, rows: Int): MeshPlan {
        val across = columns + 1
        val count = across * (rows + 1)
        val positions = FloatArray(count * 3)
        val normals = FloatArray(count * 3)
        val uvs = FloatArray(count * 2)
        for (j in 0..rows) for (i in 0..columns) {
            val k = j * across + i
            val u = i.toFloat() / columns
            val v = j.toFloat() / rows
            put(positions, k, point(u, v))
            put(normals, k, normal)
            uvs[k * 2] = u
            uvs[k * 2 + 1] = v
        }
        val indices = IntArray(columns * rows * 6)
        var n = 0
        for (j in 0 until rows) for (i in 0 until columns) {
            val a = j * across + i
            val b = a + 1
            val c = a + across
            val d = c + 1
            indices[n++] = a; indices[n++] = c; indices[n++] = b
            indices[n++] = b; indices[n++] = c; indices[n++] = d
        }
        return MeshPlan(positions, normals, uvs, indices)
    }

    /** A plain quad, all of it reading one spot of its map. */
    private fun quad(corner: Vec3, across: Vec3, up: Vec3, normal: Vec3, u: Float, v: Float): MeshPlan {
        val positions = FloatArray(12)
        val normals = FloatArray(12)
        listOf(corner, corner + across, corner + up, corner + across + up).forEachIndexed { k, p ->
            put(positions, k, p)
            put(normals, k, normal)
        }
        val uvs = FloatArray(8) { if (it % 2 == 0) u else v }
        return MeshPlan(positions, normals, uvs, intArrayOf(0, 2, 1, 1, 2, 3))
    }

    private fun join(parts: List<MeshPlan>): MeshPlan {
        val vertices = parts.sumOf { it.vertexCount }
        val positions = FloatArray(vertices * 3)
        val normals = FloatArray(vertices * 3)
        val uvs = FloatArray(vertices * 2)
        val indices = IntArray(parts.sumOf { it.indices.size })
        var base = 0
        var n = 0
        for (part in parts) {
            part.positions.copyInto(positions, base * 3)
            part.normals.copyInto(normals, base * 3)
            part.uvs.copyInto(uvs, base * 2)
            for (index in part.indices) indices[n++] = index + base
            base += part.vertexCount
        }
        return MeshPlan(positions, normals, uvs, indices)
    }

    private fun put(into: FloatArray, vertex: Int, value: Vec3) {
        into[vertex * 3] = value.x
        into[vertex * 3 + 1] = value.y
        into[vertex * 3 + 2] = value.z
    }

    private const val GRID = 12
    private const val FILM_IN_MAP = 0.62f
    private const val HOUSE_ON_WALLS = 0.55f
    private const val EDGE_V = 0.25f
    private const val BACK_V = 0.75f
}

/** Smooth hills from nothing but coordinates: the same every time, and nothing to ship. */
internal object Noise {

    /** 0 to 1, in rolling steps of about one unit. */
    fun rolling(x: Float, y: Float): Float {
        var sum = 0f
        var weight = 0.55f
        var scale = 1f
        repeat(4) { octave ->
            sum += weight * smooth(x * scale + octave * 19.7f, y * scale - octave * 7.3f)
            weight *= 0.5f
            scale *= 2.03f
        }
        return (sum / 1.03f).coerceIn(0f, 1f)
    }

    private fun smooth(x: Float, y: Float): Float {
        val ix = floor(x)
        val iy = floor(y)
        val fx = ease(x - ix)
        val fy = ease(y - iy)
        val a = at(ix.toInt(), iy.toInt())
        val b = at(ix.toInt() + 1, iy.toInt())
        val c = at(ix.toInt(), iy.toInt() + 1)
        val d = at(ix.toInt() + 1, iy.toInt() + 1)
        return lerp(lerp(a, b, fx), lerp(c, d, fx), fy)
    }

    private fun ease(t: Float) = t * t * (3f - 2f * t)

    private fun at(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }
}

/** Stars for a black sky: a direction and a brightness each. The same sky every night. */
object Stars {
    data class Star(val direction: Vec3, val brightness: Float)

    fun field(count: Int = 900): List<Star> = List(count) { i ->
        // A spiral over the sphere is even without looking like a grid; the jitter hides the spiral.
        val golden = PI.toFloat() * (3f - sqrt(5f))
        val y = 1f - 2f * (i + 0.5f) / count
        val r = sqrt(max(0f, 1f - y * y))
        val turn = golden * i + 0.9f * noise(i, 1)
        val jittered = Vec3(
            kotlin.math.cos(turn) * r + 0.06f * (noise(i, 2) - 0.5f),
            y + 0.06f * (noise(i, 3) - 0.5f),
            sin(turn) * r + 0.06f * (noise(i, 4) - 0.5f),
        ).normalized()
        // Many faint, few bright, as it is.
        Star(jittered, 0.12f + 0.88f * noise(i, 5).pow(5f))
    }

    private fun noise(i: Int, channel: Int): Float {
        var h = i * 73856093 xor channel * 19349663
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }
}
