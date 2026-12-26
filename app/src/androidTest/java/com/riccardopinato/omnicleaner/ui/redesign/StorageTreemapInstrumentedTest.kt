package com.riccardopinato.omnicleaner.ui.redesign

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riccardopinato.omnicleaner.cleaner.StorageFolderShare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageTreemapInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun onlySafeSizedFolderTileFiltersWithoutSelectingOrMutatingFiles() {
        val folders = listOf(
            StorageFolderShare("Media", 1, 999),
            StorageFolderShare("Tiny", 1, 1),
        )
        val selected = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(240.dp)) {
                    StorageTreemap(StorageTreemapLayout.build(folders, 1000), null, true) {
                        selected.add(it)
                    }
                }
            }
        }
        compose.onNodeWithTag("omni_storage_tile_0").performClick()
        compose.onNodeWithTag("omni_storage_tile_1").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("Media"), selected) }
    }

    @Test
    fun disabledMapPublishesNoClickableFolderTarget() {
        val selected = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(240.dp)) {
                    StorageTreemap(
                        StorageTreemapLayout.build(listOf(StorageFolderShare("", 1, 10)), 10),
                        null,
                        false,
                    ) { selected.add(it) }
                }
            }
        }
        compose.onNodeWithTag("omni_storage_tile_0").assertDoesNotExist()
        compose.runOnIdle { assertTrue(selected.isEmpty()) }
    }
}
