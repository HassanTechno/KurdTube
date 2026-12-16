package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The black-to-white gradient that gives the borderless buttons their 3D sheen. */
private val ButtonFillGradient: Brush
    get() =
        Brush.horizontalGradient(
            listOf(
                Color.Black.copy(alpha = 0.24f),
                Color.Transparent,
                Color.White.copy(alpha = 0.32f),
            ),
        )

/**
 * A borderless button with a black-to-white gradient sheen and a soft shadow.
 * The solid base fill keeps labels and icons readable in both light and dark themes.
 */
@Composable
fun GradientButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(percent = 50),
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = contentColorFor(containerColor),
    elevation: Dp = 2.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable () -> Unit,
) {
    Box(
        modifier =
            modifier
                .alpha(if (enabled) 1f else 0.42f)
                .shadow(elevation = if (enabled) elevation else 0.dp, shape = shape, clip = false)
                .clip(shape)
                .background(containerColor)
                .background(ButtonFillGradient)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .defaultMinSize(minWidth = 44.dp, minHeight = 40.dp)
                .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides contentColor,
            LocalTextStyle provides MaterialTheme.typography.labelLarge,
        ) {
            content()
        }
    }
}

/** A compact circular gradient button for toolbar icons. */
@Composable
fun GradientIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    GradientButton(
        onClick = onClick,
        modifier = modifier.size(44.dp),
        enabled = enabled,
        shape = CircleShape,
        elevation = 1.dp,
        contentPadding = PaddingValues(0.dp),
        content = content,
    )
}

/** A circular floating action button with the same black-to-white gradient rim. */
@Composable
fun GradientFloatingActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    GradientButton(
        onClick = onClick,
        modifier = modifier.size(56.dp),
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        elevation = 4.dp,
        contentPadding = PaddingValues(0.dp),
        content = content,
    )
}
