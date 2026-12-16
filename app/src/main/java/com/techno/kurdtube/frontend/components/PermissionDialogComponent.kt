package com.techno.kurdtube.frontend.components

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.permission.AppPermission
import com.techno.kurdtube.backend.permission.FilePermissionRequest

/*
https://developer.android.com/training/permissions/requesting
*/
@Composable
fun AppPermissionHandler(
    missingPermission: AppPermission,
    onResult: (success: Boolean) -> Unit,
    onDeny: () -> Unit,
) {
    val appPermissionRequestLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
            onResult = onResult,
        )

    val permissionName =
        remember(missingPermission) {
            missingPermission.manifestName.replace("android.permission.", "")
        }

    val permissionDescription =
        stringResource(id = missingPermission.descriptionStringId, permissionName)

    PermissionsDialogComponent(
        message = permissionDescription,
        onClickDeny = onDeny,
        onClickAllow = {
            appPermissionRequestLauncher.launch(missingPermission.manifestName)
        },
    )
}

/*
Need to request permission to edit files that we didn't create ourselves.
After an app reinstall, we don't have permission to edit previously downloaded
files anymore. The system consent dialog is shown directly: our own extra
"Permission required" dialog only made deleting/renaming files feel like the
permission was requested twice.
https://developer.android.com/training/data-storage/shared/media#update-other-apps-files
*/
@Composable
fun FilePermissionHandler(
    filePermissionRequest: FilePermissionRequest,
    onResult: (success: Boolean) -> Unit,
) {
    val filePermissionRequestLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartIntentSenderForResult(),
            onResult = {
                val success = it.resultCode == Activity.RESULT_OK
                onResult(success)
            },
        )

    LaunchedEffect(filePermissionRequest) {
        filePermissionRequestLauncher.launch(filePermissionRequest.request)
    }
}

@Composable
private fun PermissionsDialogComponent(
    message: String,
    onClickAllow: () -> Unit,
    onClickDeny: () -> Unit,
) {
    DialogComponent(
        titleId = R.string.dialog_permissions_title,
        iconId = R.drawable.icon_permissions,
        buttons =
            listOf(
                DialogButton(
                    textId = R.string.dialog_permissions_button_deny,
                    onClick = onClickDeny,
                ),
                DialogButton(
                    textId = R.string.dialog_permissions_button_allow,
                    onClick = onClickAllow,
                ),
            ),
    ) {
        Text(
            text = message,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
