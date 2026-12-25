package app.shelf.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Saved covers already decoded, shared by every screen, so scrolling back or returning from a
 * book shows them at once instead of reading the files again.
 */
object Covers {
    private const val MAX_BYTES = 64 * 1024 * 1024

    private val cache = object : LruCache<String, ImageBitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.asAndroidBitmap().allocationByteCount
    }

    private fun key(path: String, minWidth: Int) = "$path@$minWidth"

    fun cached(path: String, minWidth: Int): ImageBitmap? = cache.get(key(path, minWidth))

    /** Decodes a cover no larger than needed to be at least [minWidth] pixels wide. Null if it can't be read. */
    suspend fun load(path: String, minWidth: Int): ImageBitmap? =
        cached(path, minWidth) ?: withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= minWidth) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.also { it.prepareToDraw() }
                ?.asImageBitmap()
                ?.also { cache.put(key(path, minWidth), it) }
        }
}

/** [loading] is true until the file has been read, so the generated cover doesn't flash first. */
data class CoverImage(val bitmap: ImageBitmap?, val loading: Boolean)

/** The saved cover at [path], decoded for a space about [width] wide. */
@Composable
fun rememberCover(path: String?, width: Dp): State<CoverImage> {
    val px = with(LocalDensity.current) { width.roundToPx() }
    val cached = path?.let { Covers.cached(it, px) }
    return produceState(CoverImage(cached, loading = path != null && cached == null), path, px) {
        value = CoverImage(path?.let { Covers.load(it, px) }, loading = false)
    }
}
