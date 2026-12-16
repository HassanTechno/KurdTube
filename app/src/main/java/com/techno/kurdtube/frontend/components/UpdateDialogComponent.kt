package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.update.Update
import com.techno.kurdtube.backend.update.UpdateNotes

/**
 * Shows a newer release and its notes. Download opens the APK URL in the phone
 * browser; the browser downloads the file and the system installer asks the user
 * for confirmation.
 */
@Composable
fun UpdateDialogComponent(
    update: Update,
    onCancel: () -> Unit,
    onDownload: () -> Unit,
    onOpen: () -> Unit,
) {
    val actionButton =
        if (update.downloadUrl != null) {
            DialogButton(
                textId = R.string.dialog_update_button_download,
                onClick = onDownload,
            )
        } else {
            DialogButton(
                textId = R.string.dialog_update_button_open,
                onClick = onOpen,
            )
        }

    val descriptionResourceId = UpdateNotes.descriptionResourceId(update.version)
    val description =
        if (descriptionResourceId != null) {
            stringResource(id = descriptionResourceId)
        } else {
            UpdateNotes.resolveDescription(null, update.description)
        }

    DialogComponent(
        titleId = R.string.dialog_update_title,
        iconId = R.drawable.icon_update,
        buttons =
            listOf(
                DialogButton(
                    textId = R.string.dialog_update_button_cancel,
                    onClick = onCancel,
                ),
                actionButton,
            ),
        onDismiss = onCancel,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = update.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = update.version,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
            ) {
                Text(text = description)
            }

            Text(
                text = stringResource(id = R.string.dialog_update_browser_hint),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}
