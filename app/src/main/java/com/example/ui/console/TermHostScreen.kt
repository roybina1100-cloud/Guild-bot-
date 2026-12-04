package com.example.ui.console

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppConfigDoc
import com.example.data.CachedLicenseState
import com.example.engine.ConsoleLogEntry
import com.example.engine.ConsoleLogLevel
import com.example.engine.ConsoleUiSnapshot
import com.example.engine.EngineStatus
import com.example.ui.theme.TermHostPalette

@Composable
fun TermHostScreen(
    viewModel: TermHostViewModel,
    onOpenAdminPanel: () -> Unit
) {
    val consoleState by viewModel.consoleState.collectAsStateWithLifecycle()
    val appConfig by viewModel.appConfig.collectAsStateWithLifecycle()
    val licenseState by viewModel.licenseState.collectAsStateWithLifecycle()
    val dialogState by viewModel.dialogState.collectAsStateWithLifecycle()

    var commandText by remember { mutableStateOf("") }
    val context = LocalContext.current

    LaunchedEffect(dialogState.openAdminRequested) {
        if (dialogState.openAdminRequested) {
            viewModel.consumeAdminNavigation()
            onOpenAdminPanel()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TermHostPalette.BgDeep)
    ) {
        // Subtle cyber-grid accent lines in background
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawLine(
                color = TermHostPalette.NeonCyan.copy(alpha = 0.08f),
                start = Offset(0f, size.height * 0.18f),
                end = Offset(size.width, size.height * 0.05f),
                strokeWidth = 1.6f
            )
            drawLine(
                color = TermHostPalette.NeonMagenta.copy(alpha = 0.06f),
                start = Offset(0f, size.height * 0.88f),
                end = Offset(size.width, size.height * 0.62f),
                strokeWidth = 1.6f
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TopHeaderBar(
                    engineStatus = consoleState.engineStatus,
                    onSettingsClick = { viewModel.openSettingsDialog() }
                )

                LiveConsoleCard(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    consoleState = consoleState,
                    keyUnlocked = licenseState.isLocallyActive,
                    onLockClick = { viewModel.openKeyDialog() },
                    onHudClick = { viewModel.openHudDialog() }
                )

                ActionControlsRow(
                    onStart = { viewModel.onStartClicked() },
                    onStop = { viewModel.onStopClicked() },
                    onRestart = { viewModel.onRestartClicked() }
                )

                CommandInputBar(
                    value = commandText,
                    onValueChange = { commandText = it },
                    onSend = {
                        val trimmed = commandText.trim()
                        if (trimmed.isNotEmpty()) {
                            commandText = ""
                            viewModel.onCommandSubmitted(trimmed)
                        }
                    }
                )
            }
        }
    }

    if (dialogState.showKeyDialog) {
        KeyUnlockDialog(
            state = dialogState,
            onInputChange = { viewModel.updateKeyInput(it) },
            onDismiss = { viewModel.dismissKeyDialog() },
            onSubmit = { viewModel.submitKeyDialog() }
        )
    }

    if (dialogState.showMaintenanceDialog) {
        MaintenanceModeDialog(
            config = appConfig,
            onOpenTelegram = {
                val rawUrl = appConfig.telegramUrl.ifBlank { "https://t.me/srgamerpro" }
                val finalUrl = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://") || rawUrl.startsWith("tg://")) {
                    rawUrl
                } else {
                    "https://$rawUrl"
                }
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(finalUrl)))
                }
            },
            onDismiss = { viewModel.dismissMaintenanceDialog() }
        )
    }

    if (dialogState.showHudDialog) {
        HudOverlayDialog(
            consoleState = consoleState,
            licenseState = licenseState,
            deviceId = dialogState.deviceId,
            onDismiss = { viewModel.dismissHudDialog() }
        )
    }

    if (dialogState.showSettingsDialog) {
        SettingsDialog(
            initialRegion = licenseState.region,
            initialClanId = licenseState.clanId,
            initialProxy = licenseState.localProxy,
            initialCountry = licenseState.proxyCountry,
            proxyStatus = consoleState.proxyStatus,
            aiAutoFixEnabled = consoleState.aiAutoFixEnabled,
            aiStatusSummary = consoleState.aiStatusSummary,
            cloudConfigVersion = consoleState.cloudConfigVersion,
            cloudWorkspaceStatus = consoleState.cloudWorkspaceStatus,
            licenseState = licenseState,
            deviceId = dialogState.deviceId,
            onDismiss = { viewModel.dismissSettingsDialog() },
            onSave = { reg, clan, proxy, country -> viewModel.saveSettings(reg, clan, proxy, country) },
            onRunAiCheck = {
                viewModel.dismissSettingsDialog()
                viewModel.triggerAiHealthCheck()
            },
            onOpenKeyUnlock = {
                viewModel.dismissSettingsDialog()
                viewModel.openKeyDialog()
            }
        )
    }
}

@Composable
private fun TopHeaderBar(
    engineStatus: EngineStatus,
    onSettingsClick: () -> Unit
) {
    val (statusDotColor, pillFill) = when (engineStatus) {
        EngineStatus.IDLE -> TermHostPalette.NeonCyan to TermHostPalette.PillCyanFill
        EngineStatus.WAITING_INPUT -> TermHostPalette.NeonAmber to TermHostPalette.PillAmberFill
        EngineStatus.RUNNING -> TermHostPalette.NeonGreen to TermHostPalette.PillGreenFill
        EngineStatus.PAUSED -> TermHostPalette.NeonRed to TermHostPalette.PillRedFill
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(TermHostPalette.BgCard)
            .border(1.5.dp, TermHostPalette.NeonCyan, RoundedCornerShape(24.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(TermHostPalette.BadgeFill)
                .border(1.5.dp, TermHostPalette.NeonCyan, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.Terminal,
                contentDescription = stringResource(R.string.cd_terminal_badge),
                tint = TermHostPalette.NeonCyan,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = stringResource(R.string.header_title),
            style = MaterialTheme.typography.titleMedium,
            color = TermHostPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.width(8.dp))

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(pillFill)
                .border(1.dp, statusDotColor.copy(alpha = 0.85f), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(statusDotColor)
            )
            Text(
                text = engineStatus.pillLabel,
                style = MaterialTheme.typography.labelMedium,
                color = statusDotColor,
                maxLines = 1
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        IconButton(
            onClick = onSettingsClick,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("settings_button")
        ) {
            Icon(
                imageVector = Icons.Filled.Settings,
                contentDescription = stringResource(R.string.cd_settings),
                tint = TermHostPalette.NeonAmber,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
private fun LiveConsoleCard(
    modifier: Modifier,
    consoleState: ConsoleUiSnapshot,
    keyUnlocked: Boolean,
    onLockClick: () -> Unit,
    onHudClick: () -> Unit
) {
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            TermHostPalette.NeonCyan,
            TermHostPalette.NeonPurple,
            TermHostPalette.NeonMagenta
        )
    )
    val listState = rememberLazyListState()

    LaunchedEffect(consoleState.logs.size) {
        if (consoleState.logs.isNotEmpty()) {
            listState.animateScrollToItem(consoleState.logs.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(TermHostPalette.BgConsole)
            .border(1.6.dp, borderBrush, RoundedCornerShape(24.dp))
    ) {
        // Window Title Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(TermHostPalette.BgCard.copy(alpha = 0.72f))
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(modifier = Modifier.size(11.dp).clip(CircleShape).background(TermHostPalette.DotRed))
                Box(modifier = Modifier.size(11.dp).clip(CircleShape).background(TermHostPalette.DotYellow))
                Box(modifier = Modifier.size(11.dp).clip(CircleShape).background(TermHostPalette.DotGreen))
            }

            Spacer(modifier = Modifier.width(12.dp))

            Text(
                text = stringResource(R.string.console_title),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.4.sp
                ),
                color = TermHostPalette.TextSecondary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = consoleState.engineStatus.consoleHeader,
                style = MaterialTheme.typography.labelMedium,
                color = TermHostPalette.NeonCyan
            )

            IconButton(
                onClick = onLockClick,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("console_lock_button")
            ) {
                Icon(
                    imageVector = if (keyUnlocked) Icons.Filled.LockOpen else Icons.Filled.Lock,
                    contentDescription = stringResource(R.string.cd_lock_status),
                    tint = if (keyUnlocked) TermHostPalette.NeonGreen else TermHostPalette.NeonMagenta,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        HorizontalDivider(color = TermHostPalette.BorderSubtle, thickness = 1.dp)

        // Scrollable Console Output Area
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("live_console_logs"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(consoleState.logs, key = { it.id }) { entry ->
                ConsoleLogRow(entry)
            }
        }

        HorizontalDivider(color = TermHostPalette.BorderSubtle, thickness = 1.dp)

        // Footer Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(TermHostPalette.BgCard.copy(alpha = 0.85f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val sandboxLabel = when (consoleState.engineStatus) {
                EngineStatus.RUNNING -> "${stringResource(R.string.sandbox_prefix)} ${consoleState.activeRegion}"
                EngineStatus.WAITING_INPUT -> "${stringResource(R.string.sandbox_prefix)} INPUT"
                EngineStatus.IDLE -> "${stringResource(R.string.sandbox_prefix)} R..."
                EngineStatus.PAUSED -> "${stringResource(R.string.sandbox_prefix)} STOP"
            }

            Text(
                text = sandboxLabel,
                style = MaterialTheme.typography.labelSmall,
                color = TermHostPalette.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (keyUnlocked) TermHostPalette.PillGreenFill else TermHostPalette.PillAmberFill)
                    .border(
                        width = 1.dp,
                        color = if (keyUnlocked) TermHostPalette.NeonGreen else TermHostPalette.NeonAmber,
                        shape = RoundedCornerShape(50)
                    )
                    .clickable(onClick = onLockClick)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("key_status_pill")
            ) {
                Text(
                    text = if (keyUnlocked) stringResource(R.string.key_active) else stringResource(R.string.key_locked),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (keyUnlocked) TermHostPalette.NeonGreen else TermHostPalette.NeonAmber,
                    maxLines = 1
                )
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(TermHostPalette.PillCyanFill)
                    .border(1.dp, TermHostPalette.NeonCyan, RoundedCornerShape(50))
                    .clickable(onClick = onHudClick)
                    .padding(horizontal = 9.dp, vertical = 5.dp)
                    .testTag("hud_pill_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Laptop,
                    contentDescription = null,
                    tint = TermHostPalette.NeonCyan,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = stringResource(R.string.hud_label),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = TermHostPalette.NeonCyan,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = stringResource(R.string.footer_brand),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = TermHostPalette.NeonGreen,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ConsoleLogRow(entry: ConsoleLogEntry) {
    val color = when (entry.level) {
        ConsoleLogLevel.INFO -> TermHostPalette.TextSecondary
        ConsoleLogLevel.SUCCESS -> TermHostPalette.NeonGreen
        ConsoleLogLevel.WARNING -> TermHostPalette.NeonAmber
        ConsoleLogLevel.ERROR -> TermHostPalette.NeonRed
        ConsoleLogLevel.COMMAND -> TermHostPalette.NeonCyan
    }
    Text(
        text = entry.message,
        style = MaterialTheme.typography.bodyMedium,
        color = color
    )
}

@Composable
private fun ActionControlsRow(
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ActionPillButton(
            modifier = Modifier
                .weight(1f)
                .testTag("start_button"),
            label = stringResource(R.string.action_start),
            icon = Icons.Filled.PlayArrow,
            accentColor = TermHostPalette.NeonGreen,
            fillColor = TermHostPalette.StartFill,
            onClick = onStart
        )
        ActionPillButton(
            modifier = Modifier
                .weight(1f)
                .testTag("stop_button"),
            label = stringResource(R.string.action_stop),
            icon = Icons.Filled.Stop,
            accentColor = TermHostPalette.NeonRed,
            fillColor = TermHostPalette.StopFill,
            onClick = onStop
        )
        ActionPillButton(
            modifier = Modifier
                .weight(1f)
                .testTag("restart_button"),
            label = stringResource(R.string.action_restart),
            icon = Icons.Filled.Refresh,
            accentColor = TermHostPalette.NeonCyan,
            fillColor = TermHostPalette.RestartFill,
            onClick = onRestart
        )
    }
}

@Composable
private fun ActionPillButton(
    modifier: Modifier = Modifier,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accentColor: Color,
    fillColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(fillColor)
            .border(1.3.dp, accentColor, RoundedCornerShape(25.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = accentColor,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            ),
            color = accentColor,
            maxLines = 1
        )
    }
}

@Composable
private fun CommandInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(TermHostPalette.BgInput)
            .border(1.2.dp, TermHostPalette.BorderSubtle, RoundedCornerShape(28.dp))
            .padding(start = 18.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$",
            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
            color = TermHostPalette.NeonCyan
        )

        Spacer(modifier = Modifier.width(10.dp))

        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(
                    text = stringResource(R.string.cmd_placeholder),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                    color = TermHostPalette.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    color = TermHostPalette.TextPrimary
                ),
                cursorBrush = SolidColor(TermHostPalette.NeonCyan),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("command_input_field")
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(TermHostPalette.NeonCyan)
                .clickable(onClick = onSend)
                .testTag("send_command_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = stringResource(R.string.cd_send_command),
                tint = TermHostPalette.BgDeep,
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

@Composable
private fun KeyUnlockDialog(
    state: TermHostDialogUiState,
    onInputChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TermHostPalette.BgCard,
        titleContentColor = TermHostPalette.TextPrimary,
        textContentColor = TermHostPalette.TextSecondary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = TermHostPalette.NeonAmber)
                Text(stringResource(R.string.key_dialog_title), style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.key_dialog_desc), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = state.keyDialogInput,
                    onValueChange = onInputChange,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.key_dialog_hint)) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TermHostPalette.NeonCyan,
                        unfocusedBorderColor = TermHostPalette.BorderSubtle,
                        focusedTextColor = TermHostPalette.TextPrimary,
                        unfocusedTextColor = TermHostPalette.TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("license_key_input")
                )
                Text(
                    text = "${stringResource(R.string.key_dialog_device_id)} ${state.deviceId.take(18)}...",
                    style = MaterialTheme.typography.labelSmall,
                    color = TermHostPalette.TextMuted
                )
                if (!state.keyError.isNullOrBlank()) {
                    Text(
                        text = state.keyError,
                        style = MaterialTheme.typography.labelMedium,
                        color = TermHostPalette.NeonRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSubmit,
                enabled = !state.keyVerifying,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TermHostPalette.NeonCyan,
                    contentColor = TermHostPalette.BgDeep
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("verify_key_button")
            ) {
                if (state.keyVerifying) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TermHostPalette.BgDeep)
                } else {
                    Text(stringResource(R.string.key_dialog_unlock), fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text(stringResource(R.string.key_dialog_cancel), color = TermHostPalette.TextSecondary)
            }
        }
    )
}

@Composable
private fun MaintenanceModeDialog(
    config: AppConfigDoc,
    onOpenTelegram: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TermHostPalette.BgCard,
        titleContentColor = TermHostPalette.TextPrimary,
        textContentColor = TermHostPalette.TextSecondary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Build, contentDescription = null, tint = TermHostPalette.NeonAmber)
                Text(stringResource(R.string.maint_dialog_title), style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = config.maintenanceMessage.ifBlank { "System maintenance in progress. Join Telegram for updates." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TermHostPalette.TextPrimary
                )
                Text(
                    text = config.telegramUrl.ifBlank { "https://t.me/srgamerpro" },
                    style = MaterialTheme.typography.labelMedium,
                    color = TermHostPalette.NeonCyan
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onOpenTelegram,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TermHostPalette.NeonCyan,
                    contentColor = TermHostPalette.BgDeep
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("open_telegram_button")
            ) {
                Text(stringResource(R.string.maint_dialog_telegram), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text(stringResource(R.string.maint_dialog_close), color = TermHostPalette.TextSecondary)
            }
        }
    )
}

@Composable
private fun HudOverlayDialog(
    consoleState: ConsoleUiSnapshot,
    licenseState: CachedLicenseState,
    deviceId: String,
    onDismiss: () -> Unit
) {
    val remainingMin = ((licenseState.expiresAtMillis - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0L)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TermHostPalette.BgCard,
        titleContentColor = TermHostPalette.TextPrimary,
        textContentColor = TermHostPalette.TextSecondary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Laptop, contentDescription = null, tint = TermHostPalette.NeonCyan)
                Text(stringResource(R.string.hud_title), style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HudStatChip(Modifier.weight(1f), stringResource(R.string.hud_glory), "${consoleState.gloryCount}", TermHostPalette.NeonGreen)
                    HudStatChip(Modifier.weight(1f), stringResource(R.string.hud_matches_done), "${consoleState.matchesCompleted}", TermHostPalette.NeonCyan)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HudStatChip(Modifier.weight(1f), stringResource(R.string.hud_live_udp), "${consoleState.activeUdpMatches}", TermHostPalette.NeonAmber)
                    HudStatChip(Modifier.weight(1f), stringResource(R.string.hud_squads), "${consoleState.activeSquadCount}", TermHostPalette.NeonMagenta)
                }

                Text(
                    text = if (licenseState.isLocallyActive) {
                        "Key: ${licenseState.keyCode} | ${licenseState.activeDevices}/${licenseState.maxDevices} dev | ${remainingMin}m left"
                    } else {
                        "Key Status: Locked ($deviceId)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = TermHostPalette.TextSecondary
                )
                Text(
                    text = "Route: ${consoleState.proxyStatus}  •  Config: v${consoleState.cloudConfigVersion}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TermHostPalette.NeonCyan
                )
                Text(
                    text = "${consoleState.cloudWorkspaceStatus}  •  Vault Bots: ${consoleState.totalAccountsCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TermHostPalette.NeonGreen
                )
                Text(
                    text = "${if (consoleState.aiAutoFixEnabled) "AI ON" else "AI OFF"}  •  ${consoleState.aiStatusSummary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (consoleState.aiAutoFixEnabled) TermHostPalette.NeonGreen else TermHostPalette.TextMuted
                )

                HorizontalDivider(color = TermHostPalette.BorderSubtle)

                if (consoleState.workers.isEmpty()) {
                    Text(stringResource(R.string.hud_no_workers), style = MaterialTheme.typography.bodyMedium)
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(consoleState.workers, key = { it.uid }) { w ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(TermHostPalette.BgConsole)
                                    .border(1.dp, TermHostPalette.BorderSubtle, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${w.nickname} (S${w.squadIndex}·${w.role})",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TermHostPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Lv.${w.level} · Matches: ${w.matchesCompleted} · Live: ${w.activeMatches}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TermHostPalette.TextMuted
                                    )
                                }
                                Text(
                                    text = w.status,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (w.status == "BANNED") TermHostPalette.NeonRed else TermHostPalette.NeonGreen
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text("OK", color = TermHostPalette.NeonCyan, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun HudStatChip(
    modifier: Modifier,
    label: String,
    value: String,
    accent: Color
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(TermHostPalette.BgConsole)
            .border(1.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .padding(10.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TermHostPalette.TextMuted)
        Text(value, style = MaterialTheme.typography.titleMedium, color = accent)
    }
}

@Composable
private fun SettingsDialog(
    initialRegion: String,
    initialClanId: String,
    initialProxy: String,
    initialCountry: String,
    proxyStatus: String,
    aiAutoFixEnabled: Boolean,
    aiStatusSummary: String,
    cloudConfigVersion: Long,
    cloudWorkspaceStatus: String,
    licenseState: CachedLicenseState,
    deviceId: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String) -> Unit,
    onRunAiCheck: () -> Unit,
    onOpenKeyUnlock: () -> Unit
) {
    var selectedRegion by remember { mutableStateOf(initialRegion) }
    var clanInput by remember { mutableStateOf(initialClanId) }
    var proxyInput by remember { mutableStateOf(initialProxy) }
    var selectedCountry by remember { mutableStateOf(initialCountry.ifBlank { "AUTO" }) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TermHostPalette.BgCard,
        titleContentColor = TermHostPalette.TextPrimary,
        textContentColor = TermHostPalette.TextSecondary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Settings, contentDescription = null, tint = TermHostPalette.NeonAmber)
                Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_region), style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("BD", "IND").forEach { reg ->
                        FilterChip(
                            selected = selectedRegion == reg,
                            onClick = { selectedRegion = reg },
                            label = { Text(reg) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TermHostPalette.PillCyanFill,
                                selectedLabelColor = TermHostPalette.NeonCyan
                            )
                        )
                    }
                }

                Text(stringResource(R.string.settings_proxy_country), style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("AUTO", "BD", "IN", "SG", "ID", "US", "ALL").forEach { cc ->
                        FilterChip(
                            selected = selectedCountry.equals(cc, ignoreCase = true),
                            onClick = { selectedCountry = cc },
                            label = { Text(cc) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TermHostPalette.PillGreenFill,
                                selectedLabelColor = TermHostPalette.NeonGreen
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = clanInput,
                    onValueChange = { v -> clanInput = v.filter { it.isDigit() }.take(15) },
                    label = { Text(stringResource(R.string.settings_clan)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TermHostPalette.NeonCyan,
                        unfocusedBorderColor = TermHostPalette.BorderSubtle,
                        focusedTextColor = TermHostPalette.TextPrimary,
                        unfocusedTextColor = TermHostPalette.TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = proxyInput,
                    onValueChange = { v -> proxyInput = v.take(240) },
                    label = { Text(stringResource(R.string.settings_proxy)) },
                    placeholder = { Text(stringResource(R.string.settings_proxy_hint)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TermHostPalette.NeonGreen,
                        unfocusedBorderColor = TermHostPalette.BorderSubtle,
                        focusedTextColor = TermHostPalette.TextPrimary,
                        unfocusedTextColor = TermHostPalette.TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_proxy_input")
                )

                Text(
                    text = "Route: $proxyStatus • Config v$cloudConfigVersion",
                    style = MaterialTheme.typography.labelSmall,
                    color = TermHostPalette.NeonCyan
                )
                Text(
                    text = cloudWorkspaceStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = TermHostPalette.NeonCyan
                )
                Text(
                    text = "${if (aiAutoFixEnabled) "AI ON" else "AI OFF"} • $aiStatusSummary",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (aiAutoFixEnabled) TermHostPalette.NeonGreen else TermHostPalette.NeonAmber
                )

                if (aiAutoFixEnabled) {
                    OutlinedButton(
                        onClick = onRunAiCheck,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_run_ai_check_button")
                    ) {
                        Text(
                            stringResource(R.string.settings_run_ai_check),
                            style = MaterialTheme.typography.labelSmall,
                            color = TermHostPalette.NeonGreen
                        )
                    }
                }

                HorizontalDivider(color = TermHostPalette.BorderSubtle)

                Text(
                    text = "${stringResource(R.string.settings_account)}: ${stringResource(R.string.settings_guest_mode)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TermHostPalette.TextSecondary
                )
                Text(
                    text = if (licenseState.isLocallyActive) {
                        "Key Active: ${licenseState.keyCode}"
                    } else {
                        "Key Locked • $deviceId"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (licenseState.isLocallyActive) TermHostPalette.NeonGreen else TermHostPalette.NeonAmber
                )

                OutlinedButton(
                    onClick = onOpenKeyUnlock,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Key Unlock", style = MaterialTheme.typography.labelSmall, color = TermHostPalette.NeonCyan)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedRegion, clanInput, proxyInput, selectedCountry) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = TermHostPalette.NeonCyan,
                    contentColor = TermHostPalette.BgDeep
                ),
                modifier = Modifier.height(48.dp)
            ) {
                Text(stringResource(R.string.settings_save), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text(stringResource(R.string.key_dialog_cancel), color = TermHostPalette.TextSecondary)
            }
        }
    )
}
