package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

class DialogButton(
    val textId: Int,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
)

@Composable
fun DialogComponent(
    titleId: Int,
    iconId: Int,
    buttons: List<DialogButton> = emptyList(),
    onDismiss: () -> Unit = {},
    gradientButtons: Boolean = true,
    content: @Composable () -> Unit,
) {
    val dialogTitle = stringResource(id = titleId)

    AlertDialog(
        icon = {
            Icon(
                painter = painterResource(id = iconId),
                contentDescription = dialogTitle,
            )
        },
        title = {
            Text(text = dialogTitle)
        },
        text = content,
        confirmButton = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                buttons.forEach { dialogButton ->
                    if (gradientButtons) {
                        GradientButton(
                            onClick = dialogButton.onClick,
                            enabled = dialogButton.enabled,
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .padding(horizontal = 2.dp),
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.primary,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = stringResource(id = dialogButton.textId),
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        TextButton(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .padding(horizontal = 2.dp),
                            onClick = dialogButton.onClick,
                            enabled = dialogButton.enabled,
                        ) {
                            Text(text = stringResource(id = dialogButton.textId))
                        }
                    }
                }
            }
        },
        onDismissRequest = onDismiss,
    )
}
