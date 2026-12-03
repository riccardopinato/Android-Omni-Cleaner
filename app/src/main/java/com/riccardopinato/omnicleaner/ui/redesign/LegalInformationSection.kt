package com.riccardopinato.omnicleaner.ui.redesign

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.riccardopinato.omnicleaner.ui.theme.OmniSecondaryButton as OutlinedButton
import com.riccardopinato.omnicleaner.ui.theme.OmniTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.riccardopinato.omnicleaner.R

/**
 * User-facing offline overview, NOT the EXIF Privacy feature, a final Privacy Policy,
 * or verification of Google Play Data safety. Links only to a source-verified GitHub issue route.
 */
@Composable
internal fun LegalInformationSection() {
    var showInfo by remember { mutableStateOf(false) }
    var showSupportFallback by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.legal_info_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.legal_info_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = { showInfo = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.legal_info_open))
            }
            Text(
                stringResource(R.string.legal_support_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = {
                    runCatching { uriHandler.openUri("https://github.com/riccardopinato/Android-Omni-Cleaner/issues/new") }
                        .onFailure { showSupportFallback = true }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.legal_support_action))
            }
        }
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(stringResource(R.string.legal_info_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(stringResource(R.string.legal_info_data))
                    Text(
                        stringResource(R.string.legal_info_not_policy),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) {
                    Text(stringResource(R.string.legal_info_close))
                }
            },
        )
    }
    if (showSupportFallback) {
        AlertDialog(
            onDismissRequest = { showSupportFallback = false },
            title = { Text(stringResource(R.string.legal_support_unavailable)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.legal_support_select_link))
                    SelectionContainer { Text("https://github.com/riccardopinato/Android-Omni-Cleaner/issues/new") }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSupportFallback = false }) {
                    Text(stringResource(R.string.legal_info_close))
                }
            },
        )
    }
}
