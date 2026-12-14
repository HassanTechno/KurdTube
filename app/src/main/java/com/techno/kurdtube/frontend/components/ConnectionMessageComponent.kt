package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R

/** A button of [ConnectionMessageComponent]; the primary one is filled. */
class MessageAction(
    val text: String,
    val onClick: () -> Unit,
)

/**
 * A full-page message that replaces the embedded browser when the page cannot be
 * loaded. It explains the problem in the app language and offers a way forward
 * instead of leaving the user on the browser's "Webpage not available" page.
 */
@Composable
fun ConnectionMessageComponent(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    primaryAction: MessageAction? = null,
    secondaryAction: MessageAction? = null,
    tertiaryAction: MessageAction? = null,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
    ) {
        Icon(
            painter = painterResource(id = R.drawable.icon_error),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier =
                Modifier
                    .size(48.dp)
                    .padding(bottom = 16.dp),
        )

        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 8.dp),
        )

        if (description.isNotEmpty()) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.alpha(0.7f),
            )
        }

        primaryAction?.let { action ->
            Button(
                onClick = action.onClick,
                modifier =
                    Modifier
                        .padding(top = 24.dp)
                        .fillMaxWidth(),
            ) {
                Text(text = action.text)
            }
        }

        listOfNotNull(secondaryAction, tertiaryAction).forEach { action ->
            TextButton(
                onClick = action.onClick,
                modifier =
                    Modifier
                        .padding(top = 4.dp)
                        .fillMaxWidth()
                        .border(
                            border =
                                BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                ),
                            shape = CircleShape,
                        ),
            ) {
                Text(text = action.text)
            }
        }
    }
}
