package com.xmediasaver.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.xmediasaver.app.data.AppSettings
import com.xmediasaver.app.ui.theme.ErrorRed
import com.xmediasaver.app.ui.theme.SuccessGreen
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    cookieStatusMessage: String?,
    verifyingCookie: Boolean,
    onSaveAuthToken: (String) -> Unit,
    onVerifyAuthToken: () -> Unit,
    onClearAuthToken: () -> Unit,
    onSaveCt0Override: (String) -> Unit,
    onWorkersChange: (Int) -> Unit,
    onMaxPagesChange: (Int) -> Unit,
    onOwnPostsOnlyChange: (Boolean) -> Unit,
    onSkipExistingChange: (Boolean) -> Unit
) {
    var authInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var ct0Input by remember(settings.ct0Override) { mutableStateOf(settings.ct0Override) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineSmall
            )
            Text(
                text = "Manage your X cookie and download engine",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Cookie auth card
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Login cookie",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = if (settings.hasAuthToken) "Saved" else "Not set",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (settings.hasAuthToken) SuccessGreen else ErrorRed
                        )
                    }

                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Stored encrypted on-device with Android Keystore. Paste your X auth_token cookie value below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = authInput,
                        onValueChange = { authInput = it },
                        placeholder = {
                            Text(
                                if (settings.hasAuthToken) "Enter new auth_token to replace"
                                else "auth_token value (hex)"
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (showToken) VisualTransformation.None
                        else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showToken = !showToken }) {
                                Icon(
                                    imageVector = if (showToken) Icons.Rounded.VisibilityOff
                                    else Icons.Rounded.Visibility,
                                    contentDescription = "Toggle visibility"
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = {
                                onSaveAuthToken(authInput)
                                if (authInput.isNotBlank()) authInput = ""
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save cookie")
                        }
                        OutlinedButton(
                            onClick = onVerifyAuthToken,
                            enabled = settings.hasAuthToken && !verifyingCookie,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (verifyingCookie) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Icon(Icons.Rounded.VerifiedUser, null, Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                            Text("Test")
                        }
                        if (settings.hasAuthToken) {
                            IconButton(onClick = onClearAuthToken) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Clear cookie",
                                    tint = ErrorRed
                                )
                            }
                        }
                    }

                    if (!cookieStatusMessage.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = cookieStatusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = ct0Input,
                        onValueChange = {
                            ct0Input = it
                            onSaveCt0Override(it)
                        },
                        label = { Text("Optional ct0 CSRF override") },
                        placeholder = { Text("Auto-fetched when blank") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Engine controls card
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Scan & download engine",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Concurrent downloads", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${settings.workers}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = settings.workers.toFloat(),
                        onValueChange = { onWorkersChange(it.roundToInt()) },
                        valueRange = 1f..12f,
                        steps = 10
                    )

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Max timeline pages per scan", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${settings.maxPages}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = settings.maxPages.toFloat(),
                        onValueChange = { onMaxPagesChange(it.roundToInt()) },
                        valueRange = 5f..100f,
                        steps = 18
                    )

                    Spacer(Modifier.height(8.dp))
                    ToggleRow(
                        title = "Own posts only",
                        subtitle = "Skip reposts, quote posts, and replies to others",
                        checked = settings.ownPostsOnly,
                        onCheckedChange = onOwnPostsOnlyChange
                    )

                    Spacer(Modifier.height(10.dp))
                    ToggleRow(
                        title = "Skip existing files",
                        subtitle = "Don't re-download files already saved in XMedia",
                        checked = settings.skipExisting,
                        onCheckedChange = onSkipExistingChange
                    )
                }
            }
        }

        // Storage info card
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Storage folder",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Downloads/XMedia/<username>/photos\nDownloads/XMedia/<username>/videos",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
