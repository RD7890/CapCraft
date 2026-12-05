package io.github.artcraftandroid.capcraft.ui.editor

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import io.github.artcraftandroid.capcraft.core.filmstrip
import io.github.artcraftandroid.capcraft.core.still
import io.github.artcraftandroid.capcraft.core.waveform
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.toBitmap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The timeline's pictures and waveforms, made off the main thread and kept in memory. A miss starts
 * the work and returns null; [version] changes when anything arrives, so the timeline redraws.
 */
object Thumbs {
    val version = mutableIntStateOf(0)
    private val scope = CoroutineScope(SupervisorJob() + Threads.thumbnails)
    private val strips = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val waves = LruCache<String, FloatArray>(256)
    private val pending = ConcurrentHashMap.newKeySet<String>()

    /** Until when ([android.os.SystemClock.uptimeMillis]) the work waits: the picture is moving and needs the CPU. */
    @Volatile private var heldUntil = 0L

    /** Lets the thumbnails wait [ms] more: called while playing and while the playhead is dragged, so decoding strips does not compete with the preview. */
    fun hold(ms: Long = 400L) {
        heldUntil = android.os.SystemClock.uptimeMillis() + ms
    }

    /** Waits out a [hold]. */
    private suspend fun idle() {
        while (android.os.SystemClock.uptimeMillis() < heldUntil) delay(100)
    }

    /** The grid strips' source times are rounded outward to, so a small trim or a zoom step reuses the strip it had. */
    private const val GRID_US = 250_000L

    /** A strip of [count] frames of [path] between two source times, [height] pixels tall. */
    fun strip(path: String, fromUs: Long, toUs: Long, count: Int, height: Int): Bitmap? {
        // outward to the grid: the tiles are a little wider than the clip's stretch, never narrower
        val from = (fromUs / GRID_US) * GRID_US
        val to = if (toUs <= 0) toUs else (toUs + GRID_US - 1) / GRID_US * GRID_US
        val key = "s|$path|$from|$to|$count|$height"
        strips.get(key)?.let { return it }
        if (pending.add(key)) {
            scope.launch {
                idle()
                runCatching { filmstrip(path, from, to, count.toUInt(), height.toUInt()).toBitmap() }
                    .getOrNull()?.let { strips.put(key, it) }
                pending.remove(key)
                version.intValue++
            }
        }
        return null
    }

    /** A still (a photo, or a frame of a video at [atUs]) [width] pixels across. */
    fun still(path: String, atUs: Long, width: Int): Bitmap? {
        val key = "p|$path|$atUs|$width"
        strips.get(key)?.let { return it }
        if (pending.add(key)) {
            scope.launch {
                idle()
                runCatching { still(path, atUs, width.toUInt()).toBitmap() }.getOrNull()?.let { strips.put(key, it) }
                pending.remove(key)
                version.intValue++
            }
        }
        return null
    }

    /** [buckets] peaks of [path] between two source times, 0..1. */
    fun wave(path: String, project: String, fromUs: Long, toUs: Long, buckets: Int): FloatArray? {
        val key = "w|$path|$fromUs|$toUs|$buckets"
        waves.get(key)?.let { return it }
        if (pending.add(key)) {
            scope.launch {
                idle()
                runCatching { waveform(path, project, fromUs, toUs, buckets.toUInt()).toFloatArray() }
                    .getOrNull()?.let { waves.put(key, it) }
                pending.remove(key)
                version.intValue++
            }
        }
        return null
    }
}
