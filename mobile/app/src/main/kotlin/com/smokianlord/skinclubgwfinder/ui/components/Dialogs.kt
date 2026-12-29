package com.smokianlord.skinclubgwfinder.ui.components

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.smokianlord.skinclubgwfinder.background.DailyRefresh
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.model.QrSyncPayload
import com.smokianlord.skinclubgwfinder.model.SyncMeta
import com.smokianlord.skinclubgwfinder.model.UserProfile
import com.smokianlord.skinclubgwfinder.sync.QrHelper
import com.smokianlord.skinclubgwfinder.ui.theme.ScColors
import com.smokianlord.skinclubgwfinder.util.DateUtils

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = ScColors.Text,
    unfocusedTextColor = ScColors.Text,
    focusedContainerColor = ScColors.LogsBg,
    unfocusedContainerColor = ScColors.LogsBg,
    focusedBorderColor = ScColors.Pink,
    unfocusedBorderColor = ScColors.LineStrong,
    cursorColor = ScColors.Pink
)

@Composable
fun AddLinksDialog(
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ScColors.Surface,
        titleContentColor = ScColors.Text,
        textContentColor = ScColors.TextSoft,
        title = { Text("ADD GIVEAWAY LINKS", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Paste one or many dated giveaway links (one per line):",
                    color = ScColors.Muted,
                    fontSize = 12.5.sp
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("https://jonsandman.club/010926/", color = ScColors.Muted.copy(alpha = 0.6f)) },
                    minLines = 4,
                    maxLines = 8,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    onSubmit(text)
                },
                colors = ButtonDefaults.buttonColors(containerColor = ScColors.Hot)
            ) {
                Text("Check & Add", color = Color.White)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Cancel", color = ScColors.TextSoft)
            }
        }
    )
}

@Composable
fun SettingsDialog(
    current: AppSettings,
    onDismiss: () -> Unit,
    onSave: (AppSettings) -> Unit
) {
    var refreshAt by remember { mutableStateOf(current.dailyRefresh) }
    var deepMin by remember { mutableStateOf(current.autoDeepSearchMinutes.toString()) }
    var historyLimit by remember { mutableStateOf(current.historyLimit.toString()) }
    var notifications by remember { mutableStateOf(current.notifications) }
    var latestOnly by remember { mutableStateOf(current.historyLatestOnly) }
    var wirelessEnabled by remember { mutableStateOf(current.wirelessSyncEnabled) }
    var syncPort by remember { mutableStateOf(current.syncPort.toString()) }
    var customSyncUrl by remember { mutableStateOf(current.customSyncUrl) }
    var steamIdentity by remember { mutableStateOf(current.steamIdentity) }
    var backgroundChecks by remember { mutableStateOf(current.backgroundChecks) }
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ScColors.Surface,
        titleContentColor = ScColors.Text,
        textContentColor = ScColors.TextSoft,
        title = { Text("SETTINGS", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SettingNumberField("REFRESH ONCE A DAY AT (24-HOUR TIME, LIKE 06:00)", refreshAt, time = true) { refreshAt = it }
                SettingNumberField("DEEP SEARCH WHILE THE APP IS OPEN, EVERY (MIN, 0=OFF)", deepMin) { deepMin = it }
                SettingNumberField("WI-FI & QR SYNC PORT (DEFAULT 47821)", syncPort) { syncPort = it }

                // Your Steam account: ended giveaways' winners lists are checked for it (Won tab).
                Text("YOUR STEAM PROFILE LINK (BEST) OR NAME, WON TAB", color = ScColors.LinkColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = steamIdentity,
                    onValueChange = { steamIdentity = it },
                    placeholder = { Text("Paste your steamcommunity.com link", color = ScColors.Muted.copy(alpha = 0.6f)) },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )

                Text("SAVED SYNC URL (OPTIONAL MANUAL OVERRIDE)", color = ScColors.LinkColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = customSyncUrl,
                    onValueChange = { customSyncUrl = it },
                    placeholder = { Text("http://192.168.1.50:47821", color = ScColors.Muted.copy(alpha = 0.6f)) },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { wirelessEnabled = !wirelessEnabled }
                ) {
                    Switch(
                        checked = wirelessEnabled,
                        onCheckedChange = { wirelessEnabled = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = ScColors.Cyan,
                            uncheckedTrackColor = ScColors.Surface2
                        )
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Allow Wi-Fi & QR sync discovery on local network", fontSize = 12.5.sp, color = ScColors.Text)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { notifications = !notifications }
                ) {
                    Checkbox(
                        checked = notifications,
                        onCheckedChange = { notifications = it },
                        colors = CheckboxDefaults.colors(checkedColor = ScColors.Hot, checkmarkColor = Color.White)
                    )
                    Text("Notify when a new giveaway appears or ends today", fontSize = 12.5.sp, color = ScColors.Text)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { latestOnly = !latestOnly }
                ) {
                    Checkbox(
                        checked = latestOnly,
                        onCheckedChange = { latestOnly = it },
                        colors = CheckboxDefaults.colors(checkedColor = ScColors.Hot, checkmarkColor = Color.White)
                    )
                    Text("History shows only each creator's latest giveaway", fontSize = 12.5.sp, color = ScColors.Text)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { backgroundChecks = !backgroundChecks }
                ) {
                    Checkbox(
                        checked = backgroundChecks,
                        onCheckedChange = { backgroundChecks = it },
                        colors = CheckboxDefaults.colors(checkedColor = ScColors.Hot, checkmarkColor = Color.White)
                    )
                    Text("Do the daily Refresh also when the app is closed (never a Deep Search)", fontSize = 12.5.sp, color = ScColors.Text)
                }
                if (backgroundChecks) {
                    // Many phones stop closed apps unless you allow it, and only you can.
                    Text(
                        "Allow auto launch and background activity for this app in the phone's settings, or the phone may stop it. Tap to open them.",
                        fontSize = 11.5.sp,
                        color = ScColors.LinkColor,
                        modifier = Modifier
                            .clickable {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                                }
                            }
                            .padding(start = 14.dp, end = 4.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val next = current.copy(
                        dailyRefresh = DailyRefresh.parse(refreshAt)?.toString() ?: current.dailyRefresh,
                        autoDeepSearchMinutes = deepMin.toIntOrNull() ?: current.autoDeepSearchMinutes,
                        historyLimit = historyLimit.toIntOrNull() ?: current.historyLimit,
                        notifications = notifications,
                        historyLatestOnly = latestOnly,
                        wirelessSyncEnabled = wirelessEnabled,
                        syncPort = syncPort.toIntOrNull() ?: current.syncPort,
                        customSyncUrl = customSyncUrl.trim(),
                        steamIdentity = steamIdentity.trim(),
                        backgroundChecks = backgroundChecks
                    ).normalized()
                    onSave(next)
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = ScColors.Hot)
            ) {
                Text("Save", color = Color.White)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Cancel", color = ScColors.TextSoft)
            }
        }
    )
}

@Composable
private fun SettingNumberField(label: String, value: String, time: Boolean = false, onValueChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = ScColors.LinkColor, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = value,
            onValueChange = { input -> onValueChange(input.filter { it.isDigit() || time && it in ":." }) },
            singleLine = true,
            // Number keyboards have no colon.
            keyboardOptions = KeyboardOptions(keyboardType = if (time) KeyboardType.Text else KeyboardType.Number),
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun SyncDialog(
    settings: AppSettings,
    syncMeta: SyncMeta,
    activeProfile: UserProfile,
    profiles: List<UserProfile>,
    syncing: Boolean,
    wirelessListening: Boolean,
    wirelessAddress: String,
    wirelessPcSeen: Boolean,
    onDismiss: () -> Unit,
    onScanQr: () -> Unit,
    onShowMyQr: () -> Unit,
    onQuickReSync: () -> Unit,
    onSyncManualUrl: (String) -> Unit,
    onSwitchProfile: (String) -> Unit,
    onCreateProfile: (String) -> Unit,
    onRenameProfile: (String, String) -> Unit,
    onCopyId: (String) -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit
) {
    var showProfilesPanel by remember { mutableStateOf(false) }
    var showManualPanel by remember { mutableStateOf(false) }
    var newUserName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf(false) }
    var renameText by remember(activeProfile.userId) { mutableStateOf(activeProfile.displayName) }
    var manualUrl by remember(settings.customSyncUrl) { mutableStateOf(settings.customSyncUrl) }

    val hasPairedQr = syncMeta.lastPairedQrJson.isNotBlank() || settings.customSyncUrl.isNotBlank()
    val statusDotColor = when {
        wirelessPcSeen -> ScColors.Lime
        wirelessListening && wirelessAddress.isNotBlank() -> ScColors.Cyan
        else -> ScColors.Gold
    }
    val statusLine = when {
        wirelessPcSeen -> "Connected · ${DateUtils.formatLastChecked(syncMeta.lastSyncAt)}"
        wirelessListening && wirelessAddress.isNotBlank() -> "Ready on Wi-Fi · $wirelessAddress"
        wirelessListening -> "Connect phone & PC to same Wi-Fi"
        else -> "Wi-Fi listener disabled in Settings"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(ScColors.Surface)
                .border(1.dp, ScColors.LineStrong, RoundedCornerShape(18.dp))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Clean Top Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sync & Profiles",
                        color = ScColors.Text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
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
                            text = statusLine,
                            color = ScColors.Muted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(ScColors.Surface2)
                        .clickable { onDismiss() }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "Close",
                        color = ScColors.TextSoft,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 2. Profile Identity Section
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ScColors.LogsBg)
                    .border(1.dp, ScColors.Line, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val initial = activeProfile.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "U"
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(ScColors.Violet, ScColors.Cyan.copy(alpha = 0.7f)))),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeProfile.displayName,
                                color = ScColors.Text,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${activeProfile.userId} · Tap to copy",
                                color = ScColors.Cyan,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { onCopyId(activeProfile.userId) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (showProfilesPanel) ScColors.Pink.copy(alpha = 0.16f) else ScColors.Surface2)
                            .border(
                                1.dp,
                                if (showProfilesPanel) ScColors.Pink else ScColors.LineStrong,
                                RoundedCornerShape(8.dp)
                            )
                            .clickable { showProfilesPanel = !showProfilesPanel }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (showProfilesPanel) "Done" else "Users (${profiles.size})",
                            color = if (showProfilesPanel) ScColors.Pink else ScColors.TextSoft,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                if (syncMeta.lastSyncAt != null) {
                    HorizontalDivider(color = ScColors.Line, thickness = 1.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = syncMeta.lastSyncStatus,
                            color = ScColors.TextSoft,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = DateUtils.formatLastChecked(syncMeta.lastSyncAt),
                            color = ScColors.Muted,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                }

                if (showProfilesPanel) {
                    HorizontalDivider(color = ScColors.Line, thickness = 1.dp)
                    Text(
                        text = "SWITCH OR ADD SEPARATE USER",
                        color = ScColors.Muted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )

                    profiles.forEach { profile ->
                        val isCurrent = profile.userId == activeProfile.userId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isCurrent) ScColors.Surface2 else ScColors.Surface)
                                .border(
                                    1.dp,
                                    if (isCurrent) ScColors.Cyan.copy(alpha = 0.65f) else ScColors.Line,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { if (!isCurrent) onSwitchProfile(profile.userId) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.displayName,
                                    color = ScColors.Text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = profile.userId,
                                    color = ScColors.Muted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp
                                )
                            }
                            if (isCurrent) {
                                Text(
                                    text = if (renaming) "Cancel" else "Rename",
                                    color = ScColors.Cyan,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable {
                                        renameText = activeProfile.displayName
                                        renaming = !renaming
                                    }
                                )
                            } else {
                                Text(
                                    text = "Switch",
                                    color = ScColors.Pink,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    if (renaming) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = renameText,
                                onValueChange = { renameText = it },
                                placeholder = { Text("Profile name", color = ScColors.Muted) },
                                singleLine = true,
                                colors = fieldColors(),
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    if (renameText.isNotBlank()) {
                                        onRenameProfile(activeProfile.userId, renameText.trim())
                                        renaming = false
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = ScColors.Cyan)
                            ) {
                                Text("Save", color = ScColors.Bg, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newUserName,
                            onValueChange = { newUserName = it },
                            placeholder = { Text("New user name", color = ScColors.Muted.copy(alpha = 0.65f)) },
                            singleLine = true,
                            colors = fieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                if (newUserName.isNotBlank()) {
                                    onCreateProfile(newUserName.trim())
                                    newUserName = ""
                                }
                            },
                            enabled = newUserName.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = ScColors.Hot)
                        ) {
                            Text("Add", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // 3. Wireless QR Sync Section
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "WIRELESS SYNC",
                    color = ScColors.Muted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (syncing) {
                                Brush.horizontalGradient(listOf(ScColors.Surface2, ScColors.Surface3))
                            } else {
                                Brush.horizontalGradient(listOf(ScColors.Hot, ScColors.Pink))
                            }
                        )
                        .clickable(enabled = !syncing) { onScanQr() }
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (syncing) "Syncing over Wi-Fi..." else "Scan QR Code",
                            color = Color.White,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Point camera at PC or another phone",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 11.5.sp
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onQuickReSync,
                        enabled = !syncing && hasPairedQr,
                        shape = RoundedCornerShape(11.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 11.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Quick Sync",
                            color = if (hasPairedQr) ScColors.Lime else ScColors.Muted,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                            maxLines = 1
                        )
                    }

                    OutlinedButton(
                        onClick = onShowMyQr,
                        enabled = !syncing,
                        shape = RoundedCornerShape(11.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 11.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "My QR Code",
                            color = ScColors.Cyan,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            // 4. Giveaway List File Import / Export (Full-width readable rows)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "GIVEAWAY LIST FILE",
                    color = ScColors.Muted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ScColors.LogsBg)
                        .border(1.dp, ScColors.Line, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onImportJson() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Import Giveaway List",
                                color = ScColors.Text,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Merge giveaways from a saved file",
                                color = ScColors.Muted,
                                fontSize = 11.sp
                            )
                        }
                        Text("Import", color = ScColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    HorizontalDivider(color = ScColors.Line, thickness = 1.dp)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onExportJson() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Export Giveaway List",
                                color = ScColors.Text,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Save a backup copy of this profile",
                                color = ScColors.Muted,
                                fontSize = 11.sp
                            )
                        }
                        Text("Export", color = ScColors.Pink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // 5. Optional Manual URL Accordion
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (showManualPanel) "Manual IP / URL  ▾" else "Manual IP / URL (Optional)  ▸",
                    color = ScColors.Muted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showManualPanel = !showManualPanel }
                        .padding(vertical = 2.dp)
                )
                if (showManualPanel) {
                    OutlinedTextField(
                        value = manualUrl,
                        onValueChange = { manualUrl = it },
                        placeholder = { Text("http://192.168.1.50:47821", color = ScColors.Muted.copy(alpha = 0.6f)) },
                        singleLine = true,
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { if (manualUrl.isNotBlank()) onSyncManualUrl(manualUrl.trim()) },
                        enabled = !syncing && manualUrl.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = ScColors.Surface3),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Connect Manual URL", color = ScColors.Cyan, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
fun ShowMyQrDialog(
    profile: UserProfile,
    qrJson: String,
    wirelessAddress: String,
    onDismiss: () -> Unit,
    onCopyPayload: (String) -> Unit
) {
    val qrBitmap = remember(qrJson) { QrHelper.generateQrBitmap(qrJson, 560).asImageBitmap() }
    val wifiReady = wirelessAddress.isNotBlank()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.90f)
                .clip(RoundedCornerShape(18.dp))
                .background(ScColors.Surface)
                .border(1.dp, ScColors.LineStrong, RoundedCornerShape(18.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("My Sync QR Code", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = ScColors.Text)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    "${profile.displayName} · ${profile.userId}",
                    fontSize = 12.sp,
                    color = ScColors.Cyan,
                    fontFamily = FontFamily.Monospace
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White)
                    .border(2.dp, ScColors.Cyan, RoundedCornerShape(14.dp))
                    .padding(12.dp)
            ) {
                Image(
                    bitmap = qrBitmap,
                    contentDescription = "User Sync QR Code",
                    modifier = Modifier.size(220.dp)
                )
            }

            Text(
                text = if (wifiReady) {
                    "Scan with another phone on the same Wi-Fi ($wirelessAddress)"
                } else {
                    "Connect both devices to Wi-Fi for wireless QR sync."
                },
                color = if (wifiReady) ScColors.TextSoft else ScColors.Gold,
                fontSize = 12.sp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onCopyPayload(qrJson) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Copy Code", color = ScColors.Cyan, fontSize = 12.5.sp, maxLines = 1)
                }
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ScColors.Hot),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Done", color = Color.White, fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
fun QrUserChoiceDialog(
    scannedQr: QrSyncPayload,
    activeProfile: UserProfile,
    onMergeAndLink: () -> Unit,
    onSwitchOrCreateProfile: () -> Unit,
    onKeepCurrentSeparate: () -> Unit,
    onDismiss: () -> Unit
) {
    val targetLabel = scannedQr.userName.ifBlank { scannedQr.userId }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(18.dp))
                .background(ScColors.Surface)
                .border(1.dp, ScColors.Gold.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Pair User Profile", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = ScColors.Gold)
            Text(
                text = "This QR belongs to $targetLabel (${scannedQr.userId}). Choose how to handle your current profile (${activeProfile.displayName}):",
                color = ScColors.TextSoft,
                fontSize = 12.5.sp
            )

            Button(
                onClick = onMergeAndLink,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ScColors.Hot),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Merge into $targetLabel (Same Owner)", color = Color.White, fontSize = 12.5.sp, maxLines = 1)
            }
            OutlinedButton(
                onClick = onSwitchOrCreateProfile,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open Separate Profile: $targetLabel", color = ScColors.Cyan, fontSize = 12.5.sp, maxLines = 1)
            }
            OutlinedButton(
                onClick = onKeepCurrentSeparate,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Keep '${activeProfile.displayName}' Isolated", color = ScColors.Lime, fontSize = 12.5.sp, maxLines = 1)
            }
            OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Cancel", color = ScColors.TextSoft, fontSize = 12.5.sp)
            }
        }
    }
}

@Composable
fun InfoAlertDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ScColors.Surface,
        titleContentColor = ScColors.Text,
        textContentColor = ScColors.TextSoft,
        title = { Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(message, fontSize = 13.sp)
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = ScColors.Hot)
            ) {
                Text("OK", color = Color.White)
            }
        }
    )
}
