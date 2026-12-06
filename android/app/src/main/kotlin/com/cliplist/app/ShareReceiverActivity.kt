package com.cliplist.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cliplist.app.data.ClipListRepository
import com.cliplist.app.data.ShareSubmitOutcome
import com.cliplist.app.ui.theme.ClipListTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ShareReceiverActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val sharedImages = extractImageUris(intent)
        val repo = ClipListRepository.get(this)

        setContent {
            val themeMode by repo.settingsStore.themeModeFlow.collectAsStateWithLifecycle()
            ClipListTheme(themeMode = themeMode) {
                ShareOverlayScreen(
                    sharedText = sharedText,
                    sharedImages = sharedImages,
                    repo = repo,
                    onOpenApp = {
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            },
                        )
                        finish()
                    },
                    onDismiss = { finish() },
                )
            }
        }
    }

    private fun extractImageUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                }
            }
            else -> emptyList()
        }
    }
}

private sealed interface ShareUiState {
    data object Sending : ShareUiState
    data class Success(val message: String, val subtitle: String) : ShareUiState
    data class ScreenshotReady(val uris: List<Uri>) : ShareUiState
    data class Error(val message: String) : ShareUiState
}

@Composable
private fun ShareOverlayScreen(
    sharedText: String,
    sharedImages: List<Uri>,
    repo: ClipListRepository,
    onOpenApp: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember {
        mutableStateOf<ShareUiState>(
            if (sharedImages.isNotEmpty()) ShareUiState.ScreenshotReady(sharedImages)
            else ShareUiState.Sending,
        )
    }
    var notes by remember { mutableStateOf("") }
    var optionalUrl by remember { mutableStateOf(sharedText) }
    var autoCloseCancelled by remember { mutableStateOf(false) }

    LaunchedEffect(sharedText, sharedImages) {
        if (sharedImages.isEmpty()) {
            if (sharedText.isBlank()) {
                state = ShareUiState.Error("No link or image was shared.")
            } else {
                state = try {
                    when (val outcome = repo.submitUrlOrQueueOffline(sharedText)) {
                        is ShareSubmitOutcome.Sent -> {
                            val sub = if (outcome.response.deduplicated) {
                                "Already saved on your phone."
                            } else {
                                "Scanning locally on your phone."
                            }
                            ShareUiState.Success(outcome.response.message, sub)
                        }
                    }
                } catch (exc: Exception) {
                    ShareUiState.Error(exc.message ?: "Could not save link.")
                }
            }
        }
    }

    LaunchedEffect(state, autoCloseCancelled) {
        if (!autoCloseCancelled && state is ShareUiState.Success) {
            delay(1600)
            if (!autoCloseCancelled) onDismiss()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .padding(20.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (val s = state) {
                    is ShareUiState.Sending -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                            Column {
                                Text("Saving to ClipList...", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    sharedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    is ShareUiState.Success -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(32.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(s.message, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(s.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = {
                                autoCloseCancelled = true
                                onOpenApp()
                            }) { Text("Open ClipList") }
                            Button(onClick = onDismiss) { Text("Done") }
                        }
                    }

                    is ShareUiState.ScreenshotReady -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Default.Image, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                "Scan ${s.uris.size} Screenshot${if (s.uris.size > 1) "s" else ""}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        OutlinedTextField(
                            value = optionalUrl,
                            onValueChange = { optionalUrl = it },
                            label = { Text("Original Post URL (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            label = { Text("Notes (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
                            Button(onClick = {
                                scope.launch {
                                    state = ShareUiState.Sending
                                    try {
                                        val res = repo.uploadScreenshots(context, s.uris, optionalUrl, notes)
                                        state = ShareUiState.Success(res.message, "Extracting summary, points & links.")
                                    } catch (exc: Exception) {
                                        state = ShareUiState.Error(exc.message ?: "Upload failed")
                                    }
                                }
                            }) { Text("Scan Now") }
                        }
                    }

                    is ShareUiState.Error -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Column {
                                Text("Could not save", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(s.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = onOpenApp) { Text("Open App") }
                            Button(onClick = onDismiss) { Text("Close") }
                        }
                    }
                }
            }
        }
    }
}
