package com.example.ui.admin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.LicenseKeyDoc
import com.example.data.UiState
import com.example.ui.theme.TermHostPalette

@Composable
fun AdminPanelScreen(
    viewModel: AdminViewModel,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val keysState by viewModel.keysState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("License Key", text))
        Toast.makeText(context, "Copied: $text", Toast.LENGTH_SHORT).show()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TermHostPalette.BgDeep)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Admin Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(TermHostPalette.BgCard)
                    .border(1.4.dp, TermHostPalette.NeonMagenta, RoundedCornerShape(20.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("admin_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = TermHostPalette.NeonCyan
                    )
                }

                Icon(
                    imageVector = Icons.Filled.Shield,
                    contentDescription = null,
                    tint = TermHostPalette.NeonMagenta,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.admin_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = TermHostPalette.TextPrimary,
                        maxLines = 1
                    )
                    Text(
                        text = stringResource(R.string.admin_cloud_active),
                        style = MaterialTheme.typography.labelSmall,
                        color = TermHostPalette.NeonGreen,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!uiState.feedbackMessage.isNullOrBlank()) {
                val accent = if (uiState.isFeedbackError) TermHostPalette.NeonRed else TermHostPalette.NeonGreen
                val fill = if (uiState.isFeedbackError) TermHostPalette.PillRedFill else TermHostPalette.PillGreenFill
                Text(
                    text = uiState.feedbackMessage.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(fill)
                        .border(1.dp, accent, RoundedCornerShape(12.dp))
                        .padding(10.dp)
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 1. Key Generator Card
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(TermHostPalette.BgCard)
                            .border(1.3.dp, TermHostPalette.NeonCyan, RoundedCornerShape(20.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.Key, contentDescription = null, tint = TermHostPalette.NeonCyan)
                            Text(
                                text = stringResource(R.string.admin_key_gen_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = TermHostPalette.NeonCyan
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = uiState.maxDevicesText,
                                onValueChange = { viewModel.updateMaxDevices(it) },
                                label = { Text(stringResource(R.string.admin_max_devices)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TermHostPalette.NeonCyan,
                                    unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                    focusedTextColor = TermHostPalette.TextPrimary,
                                    unfocusedTextColor = TermHostPalette.TextPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("admin_max_devices_input")
                            )

                            OutlinedTextField(
                                value = uiState.durationText,
                                onValueChange = { viewModel.updateDuration(it) },
                                label = { Text(stringResource(R.string.admin_duration_value)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TermHostPalette.NeonCyan,
                                    unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                    focusedTextColor = TermHostPalette.TextPrimary,
                                    unfocusedTextColor = TermHostPalette.TextPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("admin_duration_input")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DurationUnit.entries.forEach { unit ->
                                FilterChip(
                                    selected = uiState.durationUnit == unit,
                                    onClick = { viewModel.updateDurationUnit(unit) },
                                    label = { Text(unit.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = TermHostPalette.PillCyanFill,
                                        selectedLabelColor = TermHostPalette.NeonCyan
                                    )
                                )
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            listOf("1", "5", "10").forEach { preset ->
                                FilterChip(
                                    selected = uiState.maxDevicesText == preset,
                                    onClick = { viewModel.updateMaxDevices(preset) },
                                    label = { Text("${preset}D") }
                                )
                            }
                        }

                        Button(
                            onClick = { viewModel.generateKey() },
                            enabled = !uiState.isGeneratingKey,
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TermHostPalette.NeonCyan,
                                contentColor = TermHostPalette.BgDeep
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("admin_generate_key_button")
                        ) {
                            if (uiState.isGeneratingKey) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TermHostPalette.BgDeep)
                            } else {
                                Text(
                                    text = stringResource(R.string.admin_generate_btn),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        uiState.lastGeneratedKey?.let { latest ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(TermHostPalette.PillGreenFill)
                                    .border(1.dp, TermHostPalette.NeonGreen, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = latest,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = TermHostPalette.NeonGreen,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { copyToClipboard(latest) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        Icons.Filled.ContentCopy,
                                        contentDescription = stringResource(R.string.cd_copy_key),
                                        tint = TermHostPalette.NeonGreen
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Maintenance Mode Card
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(TermHostPalette.BgCard)
                            .border(1.3.dp, TermHostPalette.NeonAmber, RoundedCornerShape(20.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.admin_maint_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = TermHostPalette.NeonAmber,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = uiState.maintenanceEnabled,
                                onCheckedChange = { viewModel.updateMaintenanceEnabled(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = TermHostPalette.BgDeep,
                                    checkedTrackColor = TermHostPalette.NeonAmber
                                ),
                                modifier = Modifier.testTag("admin_maintenance_switch")
                            )
                        }

                        OutlinedTextField(
                            value = uiState.maintenanceMessage,
                            onValueChange = { viewModel.updateMaintenanceMessage(it) },
                            label = { Text(stringResource(R.string.admin_maint_msg)) },
                            maxLines = 3,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TermHostPalette.NeonAmber,
                                unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                focusedTextColor = TermHostPalette.TextPrimary,
                                unfocusedTextColor = TermHostPalette.TextPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = uiState.telegramUrl,
                            onValueChange = { viewModel.updateTelegramUrl(it) },
                            label = { Text(stringResource(R.string.admin_maint_tg)) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TermHostPalette.NeonAmber,
                                unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                focusedTextColor = TermHostPalette.TextPrimary,
                                unfocusedTextColor = TermHostPalette.TextPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_telegram_input")
                        )

                        Button(
                            onClick = { viewModel.saveMaintenanceConfig() },
                            enabled = !uiState.isSavingMaintenance,
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TermHostPalette.NeonAmber,
                                contentColor = TermHostPalette.BgDeep
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("admin_save_maintenance_button")
                        ) {
                            if (uiState.isSavingMaintenance) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TermHostPalette.BgDeep)
                            } else {
                                Text(
                                    text = stringResource(R.string.admin_save_maint),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // 3. Online Engine & Proxy Sync Card
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(TermHostPalette.BgCard)
                            .border(1.3.dp, TermHostPalette.NeonGreen, RoundedCornerShape(20.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.Public, contentDescription = null, tint = TermHostPalette.NeonGreen)
                            Text(
                                text = stringResource(R.string.admin_engine_sync_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = TermHostPalette.NeonGreen,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "v${uiState.configVersion}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = TermHostPalette.NeonCyan,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(TermHostPalette.PillCyanFill)
                                    .border(1.dp, TermHostPalette.NeonCyan, RoundedCornerShape(50))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.admin_ai_autofix_toggle),
                                style = MaterialTheme.typography.labelMedium,
                                color = TermHostPalette.NeonCyan,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = uiState.aiAutoFixEnabled,
                                onCheckedChange = { viewModel.updateAiAutoFixEnabled(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = TermHostPalette.BgDeep,
                                    checkedTrackColor = TermHostPalette.NeonCyan
                                ),
                                modifier = Modifier.testTag("admin_ai_autofix_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.admin_auto_proxy_toggle),
                                style = MaterialTheme.typography.labelMedium,
                                color = TermHostPalette.TextSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = uiState.autoProxyEnabled,
                                onCheckedChange = { viewModel.updateAutoProxyEnabled(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = TermHostPalette.BgDeep,
                                    checkedTrackColor = TermHostPalette.NeonGreen
                                ),
                                modifier = Modifier.testTag("admin_auto_proxy_switch")
                            )
                        }

                        Text(
                            text = stringResource(R.string.admin_proxy_country_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = TermHostPalette.TextMuted
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("AUTO", "BD", "IN", "SG", "ID", "US", "ALL").forEach { cc ->
                                FilterChip(
                                    selected = uiState.proxyCountry.equals(cc, ignoreCase = true),
                                    onClick = { viewModel.updateProxyCountry(cc) },
                                    label = { Text(cc) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = TermHostPalette.PillGreenFill,
                                        selectedLabelColor = TermHostPalette.NeonGreen
                                    )
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.admin_proxy_list),
                                style = MaterialTheme.typography.labelMedium,
                                color = TermHostPalette.TextSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = uiState.proxyEnabled,
                                onCheckedChange = { viewModel.updateProxyEnabled(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = TermHostPalette.BgDeep,
                                    checkedTrackColor = TermHostPalette.NeonGreen
                                ),
                                modifier = Modifier.testTag("admin_proxy_switch")
                            )
                        }

                        OutlinedTextField(
                            value = uiState.proxyList,
                            onValueChange = { viewModel.updateProxyList(it) },
                            placeholder = { Text(stringResource(R.string.admin_proxy_hint)) },
                            minLines = 2,
                            maxLines = 4,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TermHostPalette.NeonGreen,
                                unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                focusedTextColor = TermHostPalette.TextPrimary,
                                unfocusedTextColor = TermHostPalette.TextPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_proxy_list_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = uiState.releaseVersion,
                                onValueChange = { viewModel.updateReleaseVersion(it) },
                                label = { Text(stringResource(R.string.admin_release_ver)) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TermHostPalette.NeonGreen,
                                    unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                    focusedTextColor = TermHostPalette.TextPrimary,
                                    unfocusedTextColor = TermHostPalette.TextPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("admin_release_ver_input")
                            )
                            OutlinedTextField(
                                value = uiState.gameVersion,
                                onValueChange = { viewModel.updateGameVersion(it) },
                                label = { Text(stringResource(R.string.admin_game_ver)) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TermHostPalette.NeonGreen,
                                    unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                    focusedTextColor = TermHostPalette.TextPrimary,
                                    unfocusedTextColor = TermHostPalette.TextPrimary
                                ),
                                modifier = Modifier
                                    .weight(1.2f)
                                    .testTag("admin_game_ver_input")
                            )
                            OutlinedTextField(
                                value = uiState.nickPrefix,
                                onValueChange = { viewModel.updateNickPrefix(it) },
                                label = { Text(stringResource(R.string.admin_nick_prefix)) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TermHostPalette.NeonGreen,
                                    unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                    focusedTextColor = TermHostPalette.TextPrimary,
                                    unfocusedTextColor = TermHostPalette.TextPrimary
                                ),
                                modifier = Modifier
                                    .weight(0.9f)
                                    .testTag("admin_nick_prefix_input")
                            )
                        }

                        OutlinedTextField(
                            value = uiState.loginUrl,
                            onValueChange = { viewModel.updateLoginUrl(it) },
                            label = { Text(stringResource(R.string.admin_login_url)) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TermHostPalette.NeonGreen,
                                unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                focusedTextColor = TermHostPalette.TextPrimary,
                                unfocusedTextColor = TermHostPalette.TextPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_login_url_input")
                        )

                        OutlinedTextField(
                            value = uiState.gopUrl,
                            onValueChange = { viewModel.updateGopUrl(it) },
                            label = { Text(stringResource(R.string.admin_gop_url)) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TermHostPalette.NeonGreen,
                                unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                focusedTextColor = TermHostPalette.TextPrimary,
                                unfocusedTextColor = TermHostPalette.TextPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_gop_url_input")
                        )

                        OutlinedTextField(
                            value = uiState.defaultBio,
                            onValueChange = { viewModel.updateDefaultBio(it) },
                            label = { Text(stringResource(R.string.admin_default_bio)) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TermHostPalette.NeonGreen,
                                unfocusedBorderColor = TermHostPalette.BorderSubtle,
                                focusedTextColor = TermHostPalette.TextPrimary,
                                unfocusedTextColor = TermHostPalette.TextPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_default_bio_input")
                        )

                        Button(
                            onClick = { viewModel.saveEngineSyncConfig() },
                            enabled = !uiState.isSavingEngineSync,
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TermHostPalette.NeonGreen,
                                contentColor = TermHostPalette.BgDeep
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("admin_save_engine_sync_button")
                        ) {
                            if (uiState.isSavingEngineSync) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TermHostPalette.BgDeep)
                            } else {
                                Text(
                                    text = stringResource(R.string.admin_save_engine_sync),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // 3. Keys List Header
                item {
                    Text(
                        text = stringResource(R.string.admin_keys_list_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = TermHostPalette.TextSecondary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                when (val ks = keysState) {
                    is UiState.Loading -> {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = TermHostPalette.NeonCyan)
                            }
                        }
                    }
                    is UiState.Error -> {
                        item {
                            Text(
                                text = ks.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TermHostPalette.NeonRed
                            )
                        }
                    }
                    is UiState.Success -> {
                        if (ks.data.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.admin_no_keys),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TermHostPalette.TextMuted
                                )
                            }
                        } else {
                            items(ks.data, key = { it.keyCode.ifBlank { it.id } }) { doc ->
                                LicenseKeyRowCard(
                                    doc = doc,
                                    onCopy = { copyToClipboard(doc.keyCode) },
                                    onToggleRevoke = { viewModel.toggleRevokeKey(doc.keyCode, doc.revoked) },
                                    onDelete = { viewModel.deleteKey(doc.keyCode) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LicenseKeyRowCard(
    doc: LicenseKeyDoc,
    onCopy: () -> Unit,
    onToggleRevoke: () -> Unit,
    onDelete: () -> Unit
) {
    val now = System.currentTimeMillis()
    val expMs = doc.expiresAt?.toDate()?.time
    val isExpired = expMs != null && expMs <= now

    val (statusLabel, statusColor) = when {
        doc.revoked -> "REVOKED" to TermHostPalette.NeonRed
        isExpired -> "EXPIRED" to TermHostPalette.NeonAmber
        expMs == null -> "UNUSED" to TermHostPalette.NeonCyan
        else -> {
            val mins = ((expMs - now) / 60_000L).coerceAtLeast(1L)
            "ACTIVE (${mins}m)" to TermHostPalette.NeonGreen
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(TermHostPalette.BgCard)
            .border(1.dp, TermHostPalette.BorderSubtle, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = doc.keyCode,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                color = TermHostPalette.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = statusColor
            )
        }

        Text(
            text = "Devices: ${doc.activeDevices.size}/${doc.maxDevices}  •  Duration: ${doc.durationMinutes} min",
            style = MaterialTheme.typography.labelSmall,
            color = TermHostPalette.TextSecondary
        )

        HorizontalDivider(color = TermHostPalette.BorderSubtle)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onCopy, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = stringResource(R.string.cd_copy_key),
                    tint = TermHostPalette.NeonCyan
                )
            }
            OutlinedButton(
                onClick = onToggleRevoke,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text(
                    text = if (doc.revoked) stringResource(R.string.admin_restore) else stringResource(R.string.admin_revoke),
                    color = if (doc.revoked) TermHostPalette.NeonGreen else TermHostPalette.NeonAmber,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.cd_delete_key),
                    tint = TermHostPalette.NeonRed
                )
            }
        }
    }
}
