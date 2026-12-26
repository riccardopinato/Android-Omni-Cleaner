package com.riccardopinato.omnicleaner.ui.redesign

import com.riccardopinato.omnicleaner.cleaner.StorageFolderShare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageTreemapLayoutTest {
    private fun share(name: String, bytes: Long) = StorageFolderShare(name, 1, bytes)

    @Test
    fun proportionalAreasAreDeterministicAndNonOverlapping() {
        val folders = listOf(share("Media", 60), share("Download", 30), share("", 10))
        val tiles = StorageTreemapLayout.build(folders, 100)
        assertEquals(tiles, StorageTreemapLayout.build(folders, 100))
        assertEquals(listOf("Media", "Download", ""), tiles.map { it.folder })
        tiles.forEach { tile ->
            assertTrue(tile.left >= 0.0 && tile.top >= 0.0)
            assertTrue(tile.left + tile.width <= 1.0 + 1e-12)
            assertTrue(tile.top + tile.height <= 1.0 + 1e-12)
            assertEquals(tile.bytes / 100.0, tile.width * tile.height, 1e-12)
        }
        for (i in tiles.indices) for (j in i + 1 until tiles.size) {
            val a = tiles[i]
            val b = tiles[j]
            val xOverlap = minOf(a.left + a.width, b.left + b.width) - maxOf(a.left, b.left)
            val yOverlap = minOf(a.top + a.height, b.top + b.height) - maxOf(a.top, b.top)
            assertFalse(xOverlap > 1e-12 && yOverlap > 1e-12)
        }
        assertEquals(1.0, tiles.sumOf { it.width * it.height }, 1e-12)
    }

    @Test
    fun capIsTenFoldersAndAnUnfilterableAggregateDistinctFromRoot() {
        val folders = (0 until 1_000).map { share(if (it == 0) "" else "dir$it", 1) }
        val tiles = StorageTreemapLayout.build(folders, 1_000)
        assertEquals(11, tiles.size)
        assertEquals(990L, tiles.single { it.folder == null }.bytes)
        assertEquals(1L, tiles.single { it.folder == "" }.bytes)
        assertEquals(1_000L, tiles.sumOf { it.bytes })
        assertEquals(1.0, tiles.sumOf { it.width * it.height }, 1e-12)
    }

    @Test
    fun noFabricatedAreaForZeroOrInconsistentData() {
        assertTrue(StorageTreemapLayout.build(emptyList(), 0).isEmpty())
        assertTrue(StorageTreemapLayout.build(listOf(share("Empty", 0)), 0).isEmpty())
        assertTrue(StorageTreemapLayout.build(listOf(share("A", 10)), 2).isEmpty())
        assertTrue(StorageTreemapLayout.build(listOf(share("A", 10)), 11).isEmpty())
        assertTrue(StorageTreemapLayout.build(listOf(share("A", -1)), 10).isEmpty())
        assertTrue(StorageTreemapLayout.build(listOf(share("A", 1), share("A", 1)), 2).isEmpty())
        val tiles = StorageTreemapLayout.build(listOf(share("A", 10), share("Empty", 0)), 10)
        assertEquals(listOf("A"), tiles.map { it.folder })
        assertEquals(1.0, tiles.single().width * tiles.single().height, 1e-12)
    }

    @Test
    fun extremeSizesStayFiniteWithoutInflatingTinyFolders() {
        val tiles = StorageTreemapLayout.build(
            listOf(share("Massive", Long.MAX_VALUE - 1), share("Tiny", 1)),
            Long.MAX_VALUE,
        )
        assertEquals(2, tiles.size)
        assertTrue(tiles.all {
            it.left.isFinite() && it.top.isFinite() &&
                it.width.isFinite() && it.height.isFinite() &&
                it.width >= 0.0 && it.height >= 0.0
        })
        assertTrue(tiles.last().width * tiles.last().height < 1e-15)
    }
}
