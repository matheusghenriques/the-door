package io.github.matheusghenriques.thedoor.ui.screen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import io.github.matheusghenriques.thedoor.R
import io.github.matheusghenriques.thedoor.data.RecoveryPreferences
import io.github.matheusghenriques.thedoor.data.RecoverySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val COMMITMENT_MAX_LENGTH = 140

/**
 * Personal commitment and Pause & Choose settings.
 *
 * Boolean choices use The Door's standard [CheckOptionRow] (filled check-circle,
 * never a switch). Behavioral targets (which apps pause before opening) are
 * designated per app in the App Limits sheet and are staged by the caller; this
 * screen never touches them. Everything here is staged and persists only at the
 * PIN/ZeroTrust step.
 */
@Composable
fun RecoverySettingsScreen(
    initialSettings: RecoverySettings = RecoverySettings(),
    onBack: () -> Unit,
    onComplete: (RecoverySettings) -> Unit
) {
    var commitment by remember { mutableStateOf(initialSettings.commitmentText) }
    var displayEnabled by remember { mutableStateOf(initialSettings.commitmentDisplayEnabled) }
    var pauseImageName by remember { mutableStateOf(initialSettings.pauseImageName) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 24.dp, vertical = 24.dp)
    ) {
        Text(
            text = stringResource(R.string.recovery_settings_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.recovery_commitment_label),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
        )

        Spacer(Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            OutlinedTextField(
                value = commitment,
                onValueChange = { if (it.length <= COMMITMENT_MAX_LENGTH) commitment = it },
                label = { Text(stringResource(R.string.recovery_commitment_label)) },
                placeholder = { Text(stringResource(R.string.recovery_commitment_hint)) },
                singleLine = true,
                supportingText = { Text("${commitment.length}/$COMMITMENT_MAX_LENGTH") },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(12.dp))

            CheckOptionRow(
                title = stringResource(R.string.recovery_commitment_display),
                checked = displayEnabled,
                onCheckedChange = { displayEnabled = it }
            )

            Spacer(Modifier.height(8.dp))

            PauseImageSection(
                pauseImageName = pauseImageName,
                onChange = { pauseImageName = it }
            )


            Text(
                text = stringResource(R.string.recovery_config_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
            )
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onBack, modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.btn_voltar))
            }
            Spacer(Modifier.width(12.dp))
            TimedButton(
                text = stringResource(R.string.btn_proximo),
                onClick = {
                    onComplete(
                        initialSettings.copy(
                            commitmentText = commitment.trim(),
                            commitmentDisplayEnabled = displayEnabled,
                            pauseImageName = pauseImageName
                        )
                    )
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/**
 * Pause image picker: a plain button (the app's configuration language, never a
 * switch), a thumbnail preview once something is chosen, and a way to remove it.
 *
 * The picked image is COPIED into the app's private file store immediately (so
 * the session screen can always read it, no URI permission involved) but the
 * chosen name is staged with every other recovery setting and only persists at
 * the PIN/ZeroTrust step — a pick that is never committed is overwritten by the
 * next pick or deleted on remove, never half-saved.
 */
@Composable
private fun PauseImageSection(pauseImageName: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf(false) }

    val preview = produceState<ImageBitmap?>(initialValue = null, pauseImageName) {
        value = if (pauseImageName.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                loadPauseImageBitmap(context, pauseImageName, 512)?.asImageBitmap()
            }
        }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val copied = withContext(Dispatchers.IO) {
                    copyPickedImageToPauseFile(context, uri, 1024)
                }
                if (copied) {
                    error = false
                    onChange(PAUSE_IMAGE_FILE_NAME)
                } else {
                    error = true
                }
            }
        }
    }

    OutlinedButton(
        onClick = { picker.launch(arrayOf("image/*")) },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(stringResource(R.string.recovery_image_choose))
    }

    if (error) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.recovery_image_error),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }

    val bitmap = preview.value
    if (bitmap != null) {
        Spacer(Modifier.height(8.dp))
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 160.dp),
            contentScale = ContentScale.Fit
        )
    }

    Spacer(Modifier.height(4.dp))
    Text(
        text = stringResource(R.string.recovery_image_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
    )

    if (pauseImageName.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        TextButton(
            onClick = {
                scope.launch {
                    withContext(Dispatchers.IO) { deletePauseImageFile(context) }
                    onChange("")
                }
            }
        ) {
            Text(stringResource(R.string.recovery_image_remove))
        }
    }
}