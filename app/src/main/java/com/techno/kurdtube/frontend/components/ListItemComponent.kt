package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R

/** One batch action in the selection toolbar. */
class SelectionAction(
    val iconId: Int,
    val textId: Int,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@ExperimentalFoundationApi
@Composable
fun ClickableListItemComponent(
    modifier: Modifier = Modifier,
    imageContent: (@Composable () -> Unit)? = null,
    text: String,
    maxLines: Int = Integer.MAX_VALUE,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    height: Dp? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Surface(
        shape = CardDefaults.shape,
        modifier =
            modifier
                .fillMaxWidth()
                .then(if (height != null) Modifier.height(height) else Modifier.height(IntrinsicSize.Min)),
    ) {
        ListItemContent(
            modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
            imageContent = imageContent,
            text = text,
            maxLines = maxLines,
            trailingContent = trailingContent,
        )
    }
}

/**
 * Header of the Songs and Playlists tabs. It carries the batch-selection switch and,
 * while a selection is active, the actions for the selected rows.
 */
@Composable
fun SelectionToolbar(
    title: String,
    selectionActive: Boolean,
    selectedCount: Int,
    onToggleSelection: () -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    actions: List<SelectionAction>,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        if (selectionActive) {
            Text(
                text = selectedCount.toString(),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            GradientButton(
                onClick = onSelectAll,
                modifier = Modifier.padding(horizontal = 4.dp),
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.primary,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(id = R.string.selection_select_all),
                    maxLines = 1,
                )
            }

            actions.forEach { action ->
                GradientIconButton(
                    onClick = action.onClick,
                    enabled = action.enabled && selectedCount > 0,
                    modifier =
                        Modifier
                            .padding(horizontal = 2.dp),
                ) {
                    Icon(
                        painter = painterResource(id = action.iconId),
                        contentDescription = stringResource(id = action.textId),
                    )
                }
            }

            GradientIconButton(
                onClick = onClearSelection,
                modifier = Modifier.padding(start = 2.dp),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.icon_close),
                    contentDescription = stringResource(id = R.string.selection_cancel),
                )
            }
        } else {
            GradientIconButton(
                onClick = onToggleSelection,
                modifier = Modifier,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.icon_select),
                    contentDescription = stringResource(id = R.string.selection_start),
                )
            }
        }
    }
}

@ExperimentalMaterial3Api
@Composable
fun CheckableListItemComponent(
    modifier: Modifier = Modifier,
    imageContent: (@Composable () -> Unit)? = null,
    text: String,
    maxLines: Int = Integer.MAX_VALUE,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    height: Dp? = null,
) {
    val elevation = if (checked) 64.dp else 0.dp
    Surface(
        shape = CardDefaults.shape,
        onCheckedChange = onCheckedChange,
        checked = checked,
        tonalElevation = elevation,
        modifier =
            modifier
                .fillMaxWidth()
                .then(if (height != null) Modifier.height(height) else Modifier.height(IntrinsicSize.Min)),
    ) {
        ListItemContent(
            imageContent = imageContent,
            text = text,
            maxLines = maxLines,
        )
    }
}

@Composable
private fun ListItemContent(
    modifier: Modifier = Modifier,
    imageContent: (@Composable () -> Unit)? = null,
    text: String,
    maxLines: Int = Integer.MAX_VALUE,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        if (imageContent != null) {
            Box(
                modifier =
                    Modifier
                        .aspectRatio(1f)
                        .fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                imageContent()
            }
        }

        Text(
            text = text,
            maxLines = maxLines,
            style = MaterialTheme.typography.bodyLarge,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .weight(1f)
                    .padding(8.dp),
        )

        trailingContent?.invoke()
    }
}
