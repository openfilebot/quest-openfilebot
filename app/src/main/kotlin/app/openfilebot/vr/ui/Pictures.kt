package app.openfilebot.vr.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.openfilebot.vr.look.Sleeve
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Pictures already decoded, so scrolling back up the wall does not blink. */
private object Pictures {
    private val held = object : LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    private fun keyOf(file: File) = "${file.path}@${file.lastModified()}"

    fun ready(file: File?): ImageBitmap? = file?.let { held.get(keyOf(it)) }

    fun load(file: File): ImageBitmap? {
        val key = keyOf(file)
        held.get(key)?.let { return it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        // Covers inside files can be posters. A tile is a few hundred pixels across.
        var shrink = 1
        while (bounds.outWidth / (shrink * 2) >= 480) shrink *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = shrink }) ?: return null
        return bitmap.asImageBitmap().also { held.put(key, it) }
    }
}

/** What stands for an upload: its own picture once there is one, two blooms of light until then. */
@Composable
fun Cover(recordKey: String, modifier: Modifier = Modifier) {
    val artwork = LocalApp.current.parts.artwork()
    val revision by artwork.revision.collectAsState()
    val picture by produceState<ImageBitmap?>(initialValue = null, recordKey, revision) {
        val file = withContext(Dispatchers.IO) { artwork.find(recordKey) }
        value = Pictures.ready(file) ?: file?.let { withContext(Dispatchers.IO) { runCatching { Pictures.load(it) }.getOrNull() } }
    }
    Sleeve(seed = recordKey, picture = picture, modifier = modifier)
}
