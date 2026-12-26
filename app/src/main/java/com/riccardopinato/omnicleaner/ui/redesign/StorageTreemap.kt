package com.riccardopinato.omnicleaner.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riccardopinato.omnicleaner.R

/**
 * Tiny rectangles deliberately have no click target: Compose can expand a small
 * clickable target past its bounds and intercept a neighbour's gesture.
 * The always-visible list below supplies a full-height button for each shown folder.
 */
@Composable
internal fun StorageTreemap(
    tiles: List<StorageTreemapTile>,
    selectedFolder: String?,
    enabled: Boolean,
    onFolder: (String) -> Unit,
) {
    if (tiles.none { it.folder != null }) return
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(220.dp).testTag("omni_storage_treemap"),
    ) {
        tiles.forEachIndexed { index, tile ->
            val w = maxWidth * tile.width.toFloat()
            val h = maxHeight * tile.height.toFloat()
            // Subpixel/zero-area cells are represented by their list entry or
            // aggregate text, never an exaggerated fake area.
            if (w < 1.dp || h < 1.dp) return@forEachIndexed
            val folder = tile.folder
            val isSelected = folder != null && folder == selectedFolder
            val name = when {
                folder == null -> stringResource(R.string.si_treemap_other)
                folder.isBlank() -> stringResource(R.string.si_root_files)
                else -> folder
            }
            val (surface, content) = when {
                folder == null -> scheme.surfaceVariant to scheme.onSurfaceVariant
                index % 3 == 0 -> scheme.primaryContainer to scheme.onPrimaryContainer
                index % 3 == 1 -> scheme.secondaryContainer to scheme.onSecondaryContainer
                else -> scheme.tertiaryContainer to scheme.onTertiaryContainer
            }
            val bytes = formatIntelligenceBytes(tile.bytes)
            val label = "$name, $bytes"
            var modifier = Modifier.offset(
                x = maxWidth * tile.left.toFloat(),
                y = maxHeight * tile.top.toFloat(),
            ).width(w).height(h).padding(1.dp).clip(shape).background(surface)
            if (isSelected) modifier = modifier.border(2.dp, scheme.primary, shape)
            // The one-dp inset on each side must not shrink a clickable
            // target below Android's 48dp touch target.
            if (enabled && folder != null && w >= 50.dp && h >= 50.dp) {
                modifier = modifier
                    .clickable(role = Role.Button) { onFolder(folder) }
                    .semantics { contentDescription = label }
                    .testTag("omni_storage_tile_$index")
            }
            Box(modifier) {
                if (w >= 90.dp && h >= 60.dp) {
                    Column(Modifier.padding(6.dp)) {
                        Text(
                            name,
                            color = content,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            bytes,
                            color = content,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
