package com.smokianlord.skinclubgwfinder.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smokianlord.skinclubgwfinder.R
import com.smokianlord.skinclubgwfinder.model.FilterField
import com.smokianlord.skinclubgwfinder.model.MainTab
import com.smokianlord.skinclubgwfinder.model.SortColumn
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
import com.smokianlord.skinclubgwfinder.ui.components.AddLinksDialog
import com.smokianlord.skinclubgwfinder.ui.components.GiveawayCard
import com.smokianlord.skinclubgwfinder.ui.components.InfoAlertDialog
import com.smokianlord.skinclubgwfinder.ui.components.QrScannerDialog
import com.smokianlord.skinclubgwfinder.ui.components.QrUserChoiceDialog
import com.smokianlord.skinclubgwfinder.ui.components.SettingsDialog
import com.smokianlord.skinclubgwfinder.ui.components.ShowMyQrDialog
import com.smokianlord.skinclubgwfinder.ui.components.StartupSplashOverlay
import com.smokianlord.skinclubgwfinder.ui.components.SyncDialog
import com.smokianlord.skinclubgwfinder.ui.theme.ScColors
import com.smokianlord.skinclubgwfinder.ui.theme.SkinClubBackdrop
import com.smokianlord.skinclubgwfinder.ui.theme.chamferShape

@Composable
fun SkinClubAppScreen(
    viewModel: MainViewModel,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val logsText by viewModel.logsFlow.collectAsStateWithLifecycle()

    var showAddLinks by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showSync by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    var showMyQr by remember { mutableStateOf(false) }
    var myQrJson by remember { mutableStateOf("") }
    var splashFinished by rememberSaveable { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        SkinClubBackdrop()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            // Header: Brand logo + Title + Version + Sync
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(chamferShape(8.dp))
                        .background(Brush.linearGradient(listOf(ScColors.Surface2, ScColors.Surface)))
                        .border(1.dp, ScColors.Hot.copy(alpha = 0.7f), chamferShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.app_brand_gift),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            viewModel.refreshWirelessServerState()
                            showSync = true
                        }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "SKINCLUB GW FINDER",
                            color = ScColors.Text,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )

                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        state.wirelessPcSeen || state.usbBridgeOnline -> ScColors.Lime
                                        state.wirelessListening && state.wirelessAddress.isNotBlank() -> ScColors.Cyan
                                        else -> ScColors.Muted
                                    }
                                )
                        )
                        Text(
                            text = "${state.activeProfile.displayName} · ${
                                when {
                                    state.wirelessPcSeen || state.usbBridgeOnline -> "Synced"
                                    state.wirelessListening && state.wirelessAddress.isNotBlank() -> "Wi-Fi Ready"
                                    else -> "Offline"
                                }
                            }",
                            color = when {
                                state.wirelessPcSeen || state.usbBridgeOnline -> ScColors.Lime
                                state.wirelessListening && state.wirelessAddress.isNotBlank() -> ScColors.Cyan
                                else -> ScColors.Muted
                            },
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                ActionButton(
                    label = "SETTINGS",
                    primary = false,
                    enabled = true,
                    compact = true,
                    onClick = { showSettings = true }
                )
                Spacer(modifier = Modifier.width(6.dp))
                ActionButton(
                    label = if (state.syncing) "SYNC..." else "SYNC",
                    primary = false,
                    accentBorder = if (state.wirelessPcSeen || state.usbBridgeOnline) ScColors.Lime else ScColors.Cyan,
                    enabled = !state.syncing,
                    compact = true,
                    onClick = {
                        viewModel.probeUsbBridgeSilent()
                        showSync = true
                    }
                )
            }

            // Glowing pink header divider
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.5.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color.Transparent,
                                ScColors.Hot.copy(alpha = 0.45f),
                                ScColors.Pink.copy(alpha = 0.45f),
                                Color.Transparent
                            )
                        )
                    )
            )

            // The three scan actions, with room between them (Settings sits by Sync in the header).
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionButton(
                    label = "DEEP SEARCH",
                    primary = true,
                    enabled = !state.scanning,
                    modifier = Modifier.weight(1.3f),
                    onClick = { viewModel.deepSearch(manual = true) }
                )
                ActionButton(
                    label = "REFRESH",
                    primary = false,
                    enabled = !state.scanning,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.refresh(manual = true) }
                )
                ActionButton(
                    label = "ADD LINKS",
                    primary = false,
                    enabled = !state.scanning,
                    modifier = Modifier.weight(1f),
                    onClick = { showAddLinks = true }
                )
            }

            // Stats Strip (2x2 grid matching PC's 4 tiles)
            StatsGrid(state = state, onSelectTab = { viewModel.selectTab(it) })

            // Tabs: a scrollable row of pills sized to their text, so counts are never cut off.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TabChip(
                    label = "CREATOR",
                    badge = state.counts.creator.toString(),
                    selected = state.activeTab == MainTab.CREATOR,
                    accent = ScColors.Lime
                ) { viewModel.selectTab(MainTab.CREATOR) }
                TabChip(
                    label = "QUIZZES",
                    badge = state.counts.quizzes.toString(),
                    selected = state.activeTab == MainTab.QUIZZES,
                    accent = ScColors.QuizPurple
                ) { viewModel.selectTab(MainTab.QUIZZES) }
                TabChip(
                    label = "JOINED",
                    badge = state.counts.joined.toString(),
                    selected = state.activeTab == MainTab.JOINED,
                    accent = ScColors.Cyan
                ) { viewModel.selectTab(MainTab.JOINED) }
                TabChip(
                    label = "HISTORY",
                    badge = state.counts.history.toString(),
                    selected = state.activeTab == MainTab.HISTORY,
                    accent = ScColors.Gold
                ) { viewModel.selectTab(MainTab.HISTORY) }
                TabChip(
                    label = "WON",
                    badge = state.counts.won.toString(),
                    selected = state.activeTab == MainTab.WON,
                    accent = ScColors.WonCoral
                ) { viewModel.selectTab(MainTab.WON) }
            }

            // Search + Filter Field + Sort Bar (or Logs action bar)
            if (state.activeTab == MainTab.LOGS) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(state.viewTitle, color = ScColors.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        val p = state.scanProgress
                        val logSub = if (state.scanning) {
                            "${p.phase} · Pages ${p.checksDone}/${p.checksTotal}"
                        } else {
                            state.viewSubtitle
                        }
                        Text(logSub, color = ScColors.Muted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ActionButton("COPY LOGS", primary = false, enabled = true) { viewModel.copyLogs() }
                        ActionButton("CLEAR", primary = false, enabled = true) { viewModel.clearLogs() }
                    }
                }
            } else {
                FilterAndSortBar(
                    state = state,
                    onQueryChange = { viewModel.updateSearchQuery(it) },
                    onFieldSelect = { viewModel.updateFilterField(it) },
                    onSortSelect = { viewModel.selectSortColumn(it) }
                )

                // Context Title + Subtitle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.viewTitle,
                        color = ScColors.Text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = state.viewSubtitle,
                        color = ScColors.Muted,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                // History only: the one-time search of each creator site for its old giveaways.
                if (state.activeTab == MainTab.HISTORY) {
                    val pending = state.oldGiveawaySites
                    ActionButton(
                        label = if (pending == 0) "OLD GIVEAWAYS: ALL FOUND"
                                else "FIND OLD GIVEAWAYS ($pending SITE${if (pending == 1) "" else "S"})",
                        primary = false,
                        enabled = pending > 0 && !state.scanning,
                        accentBorder = ScColors.Gold,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { viewModel.findOldGiveaways() }
                    )
                }
            }

            // Main Card Container with PC neon pink-to-violet gradient frame & scan strip
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    ScanStripBar(active = state.scanning || state.syncing)

                    if (state.activeTab == MainTab.LOGS) {
                        val scrollState = rememberScrollState()
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(ScColors.LogsBg)
                                .verticalScroll(scrollState)
                                .padding(10.dp)
                        ) {
                            Text(
                                text = logsText.ifBlank { "No activity logs yet." },
                                color = ScColors.LogsText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    } else if (state.items.isEmpty()) {
                        EmptyStateView(state = state)
                    } else {
                        val onOpenUrlCb = remember(viewModel) { { url: String -> viewModel.openUrl(url) } }
                        val onCopyUrlCb = remember(viewModel) { { url: String -> viewModel.copyText(url, "LINK COPIED") } }
                        val onCopyPromoCb = remember(viewModel) { { code: String -> viewModel.copyText(code, "CODE COPIED") } }
                        val onCopyPrizeCb = remember(viewModel) { { skin: String -> viewModel.copyText(skin, "SKIN COPIED") } }
                        val onToggleJoinCb = remember(viewModel) { { item: com.smokianlord.skinclubgwfinder.model.GiveawayItem -> viewModel.toggleJoin(item) } }
                        val isQuiz = state.activeTab == MainTab.QUIZZES
                        val isJoined = state.activeTab == MainTab.JOINED
                        val isHistory = state.activeTab == MainTab.HISTORY || state.activeTab == MainTab.WON
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(
                                items = state.items,
                                key = { GiveawayInfo.giveawayKey(it.url).ifEmpty { it.hashCode().toString() } },
                                contentType = { if (isQuiz) "quiz" else "giveaway" }
                            ) { item ->
                                GiveawayCard(
                                    item = item,
                                    isQuizView = isQuiz,
                                    isJoinedView = isJoined,
                                    isHistoryView = isHistory,
                                    scanning = state.scanning,
                                    onOpenUrl = onOpenUrlCb,
                                    onCopyUrl = onCopyUrlCb,
                                    onCopyPromo = onCopyPromoCb,
                                    onCopyPrize = onCopyPrizeCb,
                                    onToggleJoin = onToggleJoinCb
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Status Bar (Logs button + dot + status + last checked, matching PC MainForm)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TabChip(
                    label = "LOGS",
                    badge = null,
                    selected = state.activeTab == MainTab.LOGS,
                    accent = ScColors.Pink,
                    compact = true
                ) {
                    viewModel.selectTab(if (state.activeTab == MainTab.LOGS) MainTab.CREATOR else MainTab.LOGS)
                }
                Spacer(modifier = Modifier.width(8.dp))

                val dotColor = when (state.statusTone) {
                    StatusTone.SUCCESS -> ScColors.Lime
                    StatusTone.WARNING -> ScColors.Gold
                    StatusTone.ERROR -> ScColors.Danger
                    StatusTone.NORMAL -> ScColors.Lime
                }
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = state.statusText,
                    color = when (state.statusTone) {
                        StatusTone.SUCCESS -> ScColors.Lime
                        StatusTone.WARNING -> ScColors.Gold
                        StatusTone.ERROR -> ScColors.Danger
                        StatusTone.NORMAL -> ScColors.Muted
                    },
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = state.lastCheckedText,
                    color = ScColors.Muted,
                    fontSize = 10.5.sp,
                    maxLines = 1
                )
            }
        }

        // Copy / Action Toast
        state.toastMessage?.let { toast ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 52.dp)
                    .clip(chamferShape(8.dp))
                    .background(ScColors.Surface3)
                    .border(1.dp, ScColors.Cyan, chamferShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = toast,
                    color = ScColors.Text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
        }

        StartupSplashOverlay(
            visible = !splashFinished,
            dataReady = state.initialLoaded,
            onFinished = { splashFinished = true }
        )
    }

    if (showAddLinks) {
        AddLinksDialog(
            onDismiss = { showAddLinks = false },
            onSubmit = { viewModel.addLinks(it) }
        )
    }

    if (showSettings) {
        SettingsDialog(
            current = state.settings,
            onDismiss = { showSettings = false },
            onSave = { viewModel.saveSettings(it) }
        )
    }

    if (showSync) {
        SyncDialog(
            settings = state.settings,
            syncMeta = state.syncMeta,
            activeProfile = state.activeProfile,
            profiles = state.profiles,
            syncing = state.syncing,
            wirelessListening = state.wirelessListening,
            wirelessAddress = state.wirelessAddress,
            wirelessPcSeen = state.wirelessPcSeen,
            onDismiss = { showSync = false },
            onScanQr = {
                showSync = false
                showQrScanner = true
            },
            onShowMyQr = {
                myQrJson = viewModel.buildMyQrJson()
                showMyQr = true
            },
            onQuickReSync = {
                showSync = false
                viewModel.quickReSyncLastQr()
            },
            onSyncManualUrl = { url ->
                showSync = false
                viewModel.syncOverUsbOrLan(url)
            },
            onSwitchProfile = { userId -> viewModel.switchUserProfile(userId) },
            onCreateProfile = { name -> viewModel.createUserProfile(name) },
            onRenameProfile = { userId, name -> viewModel.renameUserProfile(userId, name) },
            onCopyId = { id -> viewModel.copyText(id, "USER ID COPIED") },
            onExportJson = {
                showSync = false
                onExportJson()
            },
            onImportJson = {
                showSync = false
                onImportJson()
            }
        )
    }

    if (showQrScanner) {
        QrScannerDialog(
            onDismiss = { showQrScanner = false },
            onQrScanned = { raw ->
                showQrScanner = false
                viewModel.handleScannedQr(raw)
            }
        )
    }

    if (showMyQr) {
        ShowMyQrDialog(
            profile = state.activeProfile,
            qrJson = myQrJson,
            wirelessAddress = state.wirelessAddress,
            onDismiss = { showMyQr = false },
            onCopyPayload = { text -> viewModel.copyText(text, "QR SYNC CODE COPIED") }
        )
    }

    state.pendingQrMismatch?.let { mismatch ->
        QrUserChoiceDialog(
            scannedQr = mismatch,
            activeProfile = state.activeProfile,
            onMergeAndLink = { viewModel.resolveQrMismatchMerge() },
            onSwitchOrCreateProfile = { viewModel.resolveQrMismatchSwitchProfile() },
            onKeepCurrentSeparate = { viewModel.resolveQrMismatchKeepCurrent() },
            onDismiss = { viewModel.dismissQrMismatch() }
        )
    }

    val dlgTitle = state.infoDialogTitle
    val dlgMsg = state.infoDialogMessage
    if (dlgTitle != null && dlgMsg != null) {
        InfoAlertDialog(
            title = dlgTitle,
            message = dlgMsg,
            onDismiss = { viewModel.dismissInfoDialog() }
        )
    }
}

@Composable
private fun ActionButton(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    accentBorder: Color? = null,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    val shape = chamferShape(7.dp)
    val bgBrush = when {
        !enabled -> SolidColor(ScColors.Surface2.copy(alpha = 0.5f))
        primary -> Brush.horizontalGradient(listOf(ScColors.Pink, ScColors.Hot))
        else -> SolidColor(ScColors.Surface2.copy(alpha = 0.85f))
    }
    val borderColor = when {
        !enabled -> ScColors.Line.copy(alpha = 0.6f)
        primary -> Color.Transparent
        accentBorder != null -> accentBorder.copy(alpha = 0.6f)
        else -> ScColors.Line
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(bgBrush)
            .border(1.dp, borderColor, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 8.dp else 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (enabled) Color.White else ScColors.Muted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatsGrid(state: MainUiState, onSelectTab: (MainTab) -> Unit) {
    val stats = state.stats
    // One compact row of four figures.
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(
                label = "ACTIVE",
                value = stats.activeCount.toString(),
                subtitle = stats.activeSubtitle,
                accent = ScColors.Lime,
                iconRes = R.drawable.app_brand_gift,
                modifier = Modifier.weight(1f),
                onClick = { onSelectTab(MainTab.CREATOR) }
            )
            StatTile(
                label = "ENDING",
                value = stats.endingCount.toString(),
                subtitle = stats.endingSubtitle,
                accent = ScColors.Hot,
                iconRes = R.drawable.icon_stopwatch,
                modifier = Modifier.weight(1f),
                onClick = { onSelectTab(MainTab.CREATOR) }
            )
            StatTile(
                label = "JOINED",
                value = stats.joinedCount.toString(),
                subtitle = stats.joinedSubtitle,
                accent = ScColors.Cyan,
                iconRes = R.drawable.icon_check,
                modifier = Modifier.weight(1f),
                onClick = { onSelectTab(MainTab.JOINED) }
            )
            StatTile(
                label = "CHEAPEST",
                value = stats.cheapestValue,
                subtitle = stats.cheapestSubtitle,
                accent = ScColors.Gold,
                iconRes = R.drawable.icon_money_bag,
                modifier = Modifier.weight(1f),
                onClick = { onSelectTab(MainTab.CREATOR) }
            )
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    subtitle: String,
    accent: Color,
    iconRes: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    // A small figure card: the number, and its label under an accent dot. The longer detail
    // line and icon are left out to keep the top of the screen calm.
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(ScColors.Surface.copy(alpha = 0.85f))
            .border(1.dp, ScColors.Line.copy(alpha = 0.7f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(value, color = ScColors.Text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(accent))
            Spacer(modifier = Modifier.width(4.dp))
            Text(label, color = ScColors.Muted, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TabChip(
    label: String,
    badge: String?,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    // A pill: tinted with the tab's color when selected, quiet otherwise.
    val shape = RoundedCornerShape(50)
    val bg = SolidColor(if (selected) accent.copy(alpha = 0.22f) else ScColors.Surface.copy(alpha = 0.7f))
    val border = if (selected) accent.copy(alpha = 0.9f) else ScColors.Line.copy(alpha = 0.7f)
    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(
                horizontal = if (compact) 12.dp else 11.dp,
                vertical = if (compact) 6.dp else 6.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else ScColors.TextSoft,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            softWrap = false,
            maxLines = 1
        )
        if (badge != null) {
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) accent else ScColors.Surface3)
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(
                    text = badge,
                    color = if (selected) ScColors.Bg else ScColors.TextSoft,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    softWrap = false,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun FilterAndSortBar(
    state: MainUiState,
    onQueryChange: (String) -> Unit,
    onFieldSelect: (FilterField) -> Unit,
    onSortSelect: (SortColumn) -> Unit
) {
    var showFieldMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var searchFocused by remember { mutableStateOf(false) }

    val availableSorts = if (state.activeTab == MainTab.QUIZZES) {
        listOf(SortColumn.CREATOR, SortColumn.LINK, SortColumn.PRIZE_POOL, SortColumn.TICKET, SortColumn.DEADLINE)
    } else {
        SortColumn.entries.toList()
    }
    val sortName = when (state.sortState.column) {
        SortColumn.CREATOR -> if (state.activeTab == MainTab.QUIZZES) "Quiz" else "Creator"
        SortColumn.LINK -> "Link"
        SortColumn.PRIZE_POOL -> if (state.activeTab == MainTab.QUIZZES) "1st Prize" else "Prize Pool"
        SortColumn.TICKET -> if (state.activeTab == MainTab.QUIZZES) "People" else "Tickets"
        SortColumn.PROMOCODE -> "Promocode"
        SortColumn.MINIMUM_DEPOSIT -> "Min Deposit"
        SortColumn.DEADLINE -> "Deadline"
    }
    val arrow = if (state.sortState.ascending) "↑" else "↓"

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box {
            Box(
                modifier = Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(ScColors.Surface2)
                    .border(1.dp, ScColors.LineStrong, RoundedCornerShape(7.dp))
                    .clickable { showFieldMenu = true }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = state.filterField.label,
                    color = ScColors.TextSoft,
                    fontSize = 10.5.sp,
                    maxLines = 1
                )
            }
            DropdownMenu(
                expanded = showFieldMenu,
                onDismissRequest = { showFieldMenu = false },
                modifier = Modifier.background(ScColors.Surface2)
            ) {
                FilterField.entries.forEach { field ->
                    DropdownMenuItem(
                        text = { Text(field.label, color = ScColors.Text, fontSize = 12.5.sp) },
                        onClick = {
                            onFieldSelect(field)
                            showFieldMenu = false
                        }
                    )
                }
            }
        }

        // Sleek vertically centered search box matching PC's TextField
        Row(
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(ScColors.LogsBg)
                .border(1.dp, if (searchFocused) ScColors.Pink else ScColors.LineStrong, RoundedCornerShape(7.dp))
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (state.searchQuery.isEmpty()) {
                    Text(
                        text = "Search giveaways...",
                        color = ScColors.Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = state.searchQuery,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = ScColors.Text, fontSize = 12.sp),
                    cursorBrush = SolidColor(ScColors.Pink),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { searchFocused = it.isFocused }
                )
            }
            if (state.searchQuery.isNotEmpty()) {
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "✕",
                    color = ScColors.Muted,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { onQueryChange("") }
                        .padding(4.dp)
                )
            }
        }

        Box {
            Box(
                modifier = Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(ScColors.Surface2)
                    .border(1.dp, ScColors.Hot.copy(alpha = 0.6f), RoundedCornerShape(7.dp))
                    .clickable { showSortMenu = true }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$sortName $arrow",
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            DropdownMenu(
                expanded = showSortMenu,
                onDismissRequest = { showSortMenu = false },
                modifier = Modifier.background(ScColors.Surface2)
            ) {
                availableSorts.forEach { col ->
                    val label = when (col) {
                        SortColumn.CREATOR -> if (state.activeTab == MainTab.QUIZZES) "Quiz" else "Creator"
                        SortColumn.LINK -> "Link"
                        SortColumn.PRIZE_POOL -> if (state.activeTab == MainTab.QUIZZES) "1st Prize" else "Prize Pool"
                        SortColumn.TICKET -> if (state.activeTab == MainTab.QUIZZES) "People" else "Tickets"
                        SortColumn.PROMOCODE -> "Promocode"
                        SortColumn.MINIMUM_DEPOSIT -> "Min Deposit"
                        SortColumn.DEADLINE -> "Deadline"
                    }
                    DropdownMenuItem(
                        text = {
                            val activeMark = if (state.sortState.column == col) " $arrow" else ""
                            Text("$label$activeMark", color = ScColors.Text, fontSize = 12.5.sp)
                        },
                        onClick = {
                            onSortSelect(col)
                            showSortMenu = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ScanStripBar(active: Boolean) {
    if (!active) {
        Box(modifier = Modifier.fillMaxWidth().height(3.dp))
        return
    }
    val transition = rememberInfiniteTransition(label = "scan")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scanPos"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(ScColors.LogsBg)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.35f + 0.65f * progress)
                .height(3.dp)
                .background(Brush.horizontalGradient(listOf(ScColors.Violet, ScColors.Pink, ScColors.Cyan)))
        )
    }
}

@Composable
private fun EmptyStateView(state: MainUiState) {
    val hasSearch = state.searchQuery.isNotBlank()
    val heading = when {
        hasSearch -> if (state.activeTab == MainTab.QUIZZES) "NO MATCHING QUIZZES" else "NO MATCHING GIVEAWAYS"
        state.activeTab == MainTab.QUIZZES -> "NO QUIZZES LOADED YET"
        state.activeTab == MainTab.JOINED -> "NOTHING JOINED YET"
        state.activeTab == MainTab.HISTORY -> "NO HISTORY YET"
        state.activeTab == MainTab.WON -> if (state.settings.steamIdentity.isBlank()) "SET YOUR STEAM ACCOUNT" else "NO WINS FOUND YET"
        else -> "NO CREATOR GIVEAWAYS"
    }
    val detail = when {
        hasSearch -> "Try another search, or tap ✕ to clear."
        state.activeTab == MainTab.QUIZZES -> "Tap Refresh or Sync to load quizzes."
        state.activeTab == MainTab.JOINED -> "Use the + button on a giveaway to save it here."
        state.activeTab == MainTab.HISTORY -> "Ended giveaways are kept here automatically."
        state.activeTab == MainTab.WON -> if (state.settings.steamIdentity.isBlank())
            "Add your Steam profile link or name in Settings, then tap Refresh."
        else
            "Ended giveaways' winners lists are checked for your Steam account on every Refresh."
        else -> "Tap Sync to pull your PC data over USB, or Refresh / Deep Search online."
    }
    val iconRes = when {
        hasSearch -> R.drawable.icon_magnifier
        state.activeTab == MainTab.HISTORY -> R.drawable.icon_hourglass
        state.activeTab == MainTab.WON -> R.drawable.icon_trophy
        state.activeTab == MainTab.JOINED -> R.drawable.icon_check
        else -> R.drawable.icon_package
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = iconRes),
            contentDescription = null,
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = heading,
            color = ScColors.Text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = detail,
            color = ScColors.Muted,
            fontSize = 12.5.sp,
            textAlign = TextAlign.Center
        )
    }
}
