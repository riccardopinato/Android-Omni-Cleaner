package com.riccardopinato.omnicleaner.ui.redesign

import com.riccardopinato.omnicleaner.cleaner.StorageFolderShare
import kotlin.math.abs

/**
 * Bounded, read-only view over an already computed Storage Intelligence report.
 * A null folder identifies the aggregate (not a filter); "" is the real root.
 */
internal data class StorageTreemapTile(
    val folder: String?,
    val bytes: Long,
    val left: Double,
    val top: Double,
    val width: Double,
    val height: Double,
)

internal object StorageTreemapLayout {
    const val maxFolders = 10

    private data class Item(val folder: String?, val bytes: Long)

    fun build(folders: List<StorageFolderShare>, indexedBytes: Long): List<StorageTreemapTile> {
        if (indexedBytes <= 0L) return emptyList()
        // Report shares are already sorted by bytes, then name. No extra scan or sort.
        val visible = folders.take(maxFolders)
        if (visible.any { it.bytes < 0L } ||
            visible.map { it.name }.distinct().size != visible.size
        ) return emptyList()
        var remaining = indexedBytes
        val items = mutableListOf<Item>()
        for (share in visible) {
            if (share.bytes > remaining) return emptyList()
            remaining -= share.bytes
            if (share.bytes > 0L) items.add(Item(share.name, share.bytes))
        }
        // Never represent unexplained bytes as other folders if there are no omitted folders.
        if (remaining > 0L) {
            if (folders.size <= maxFolders) return emptyList()
            items.add(Item(null, remaining))
        }
        val tiles = mutableListOf<StorageTreemapTile>()
        partition(items, 0.0, 0.0, 1.0, 1.0, tiles)
        return tiles
    }

    private fun partition(
        items: List<Item>,
        left: Double,
        top: Double,
        width: Double,
        height: Double,
        output: MutableList<StorageTreemapTile>,
    ) {
        if (items.isEmpty()) return
        if (items.size == 1) {
            val item = items.first()
            output.add(StorageTreemapTile(item.folder, item.bytes, left, top, width, height))
            return
        }
        val total = items.sumOf { it.bytes.toDouble() }
        var subtotal = 0.0
        var bestSubtotal = 0.0
        var split = 1
        var bestDistance = Double.POSITIVE_INFINITY
        // Choose a contiguous split nearest half the byte total. The recursion
        // is bounded to at most eleven leaves (ten folders and one remainder).
        for (i in 1 until items.size) {
            subtotal += items[i - 1].bytes.toDouble()
            val distance = abs(subtotal - total / 2.0)
            if (distance < bestDistance) {
                bestDistance = distance
                bestSubtotal = subtotal
                split = i
            }
        }
        val fraction = (bestSubtotal / total).coerceIn(0.0, 1.0)
        if (width >= height) {
            val first = width * fraction
            partition(items.subList(0, split), left, top, first, height, output)
            partition(items.subList(split, items.size), left + first, top, width - first, height, output)
        } else {
            val first = height * fraction
            partition(items.subList(0, split), left, top, width, first, output)
            partition(items.subList(split, items.size), left, top + first, width, height - first, output)
        }
    }
}
