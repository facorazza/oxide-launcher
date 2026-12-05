package dev.oxide.launcher

import android.graphics.Bitmap
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Decodes launcher icons off the main thread and keeps the recent ones in an
 * [LruCache] (plan.md section 6).
 *
 * The cache is only ever touched on the main thread: `load` runs there and the
 * decode coroutine hops back before storing.
 */
class IconLoader(
    private val repository: AppRepository,
    private val sizePx: Int,
) {
    private val cache = LruCache<String, Bitmap>(MAX_CACHED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Call from the main thread. [onLoaded] is also called on the main thread. */
    fun load(id: String, onLoaded: (Bitmap) -> Unit) {
        cache.get(id)?.let {
            onLoaded(it)
            return
        }
        scope.launch {
            val bitmap = repository.icon(id, sizePx) ?: return@launch
            withContext(Dispatchers.Main) {
                cache.put(id, bitmap)
                onLoaded(bitmap)
            }
        }
    }

    fun close() {
        scope.cancel()
        cache.evictAll()
    }

    private companion object {
        /** Icons dominate this app's memory; 64 covers any list we show. */
        const val MAX_CACHED = 64
    }
}
