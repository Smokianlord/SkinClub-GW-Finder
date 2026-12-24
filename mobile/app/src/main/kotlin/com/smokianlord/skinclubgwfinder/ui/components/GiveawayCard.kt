package com.smokianlord.skinclubgwfinder.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smokianlord.skinclubgwfinder.R
import com.smokianlord.skinclubgwfinder.model.GiveawayItem
import com.smokianlord.skinclubgwfinder.scanner.GiveawayInfo
import com.smokianlord.skinclubgwfinder.scanner.ScannerParsing
import com.smokianlord.skinclubgwfinder.scanner.ScannerQuizzes
import com.smokianlord.skinclubgwfinder.ui.theme.ScColors
import com.smokianlord.skinclubgwfinder.ui.theme.chamferShape
import com.smokianlord.skinclubgwfinder.util.DateUtils
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

private val CardShape = RoundedCornerShape(10.dp)
private val LinkRowShape = RoundedCornerShape(7.dp)
private val ProgressTrackShape = RoundedCornerShape(3.dp)
private val CopyButtonShape = RoundedCornerShape(6.dp)
private val CardBgColor = ScColors.Surface.copy(alpha = 0.92f)
private val LinkRowBgColor = ScColors.LogsBg.copy(alpha = 0.55f)
private val LinkRowBorderColor = ScColors.Line.copy(alpha = 0.8f)
private val PromoRowBgColor = ScColors.LogsBg.copy(alpha = 0.85f)
private val CopyBtnBgColor = ScColors.Surface2.copy(alpha = 0.7f)
private val CopyBtnBorderColor = ScColors.LineStrong.copy(alpha = 0.7f)
private val ProgressTrackColor = Color(0xFF0A081A)

@Composable
fun GiveawayCard(
    item: GiveawayItem,
    isQuizView: Boolean,
    isJoinedView: Boolean,
    isHistoryView: Boolean,
    scanning: Boolean,
    onOpenUrl: (String) -> Unit,
    onCopyUrl: (String) -> Unit,
    onCopyPromo: (String) -> Unit,
    onCopyPrize: (String) -> Unit = {},
    onToggleJoin: (GiveawayItem) -> Unit
) {
    val ended = item.status.equals("ended", ignoreCase = true)
    val creatorName = item.creator.ifBlank { "Unknown" }
    val initial = remember(creatorName) {
        creatorName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    }
    val avatarTone = remember(creatorName, ended) {
        val raw = ScColors.AvatarPalette[abs(creatorName.lowercase().hashCode()) % ScColors.AvatarPalette.size]
        if (ended) ScColors.mix(raw, ScColors.LineStrong, 0.6f) else raw
    }
    val avatarBrush = remember(avatarTone) {
        Brush.linearGradient(
            colors = listOf(
                ScColors.mix(ScColors.Surface2, avatarTone, 0.55f),
                ScColors.mix(ScColors.Surface, avatarTone, 0.18f)
            )
        )
    }
    val fore = if (ended) ScColors.EndedText else ScColors.Text
    val tileShape = chamferShape(8.dp)
    val shortUrl = remember(item.url) { GiveawayInfo.shortUrl(item.url) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardBgColor, CardShape)
            .border(1.dp, ScColors.Line.copy(alpha = 0.6f), CardShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Top Row: Avatar + Creator/Quiz + Deadline badge + Join/Remove button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(tileShape)
                    .background(avatarBrush)
                    .border(1.dp, avatarTone.copy(alpha = 0.78f), tileShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initial,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = creatorName,
                    color = fore,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (isQuizView) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
                DeadlineSubtitle(item = item, isQuizView = isQuizView, isJoinedView = isJoinedView, isHistoryView = isHistoryView)
            }

            // No join button on a giveaway that is already over (unless it was joined: then it can be removed).
            if (!isQuizView && !(ended && !item.joined && !isJoinedView)) {
                Spacer(modifier = Modifier.width(8.dp))
                val removeIcon = isJoinedView || item.joined
                val actionTone = if (removeIcon) ScColors.Danger else ScColors.Lime
                val btnBg = remember(actionTone, scanning) {
                    ScColors.mix(ScColors.Surface, actionTone, if (scanning) 0.08f else 0.20f)
                }
                val btnBorder = remember(actionTone, scanning) {
                    ScColors.mix(ScColors.Surface2, actionTone, if (scanning) 0.25f else 0.65f)
                }
                val strokeColor = remember(actionTone, scanning) {
                    if (scanning) ScColors.Muted else ScColors.mix(actionTone, Color.White, 0.25f)
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(tileShape)
                        .background(btnBg)
                        .border(1.2.dp, btnBorder, tileShape)
                        .clickable(enabled = !scanning) { onToggleJoin(item) },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(12.dp)) {
                        if (removeIcon) {
                            drawLine(strokeColor, Offset(1f, 1f), Offset(size.width - 1f, size.height - 1f), strokeWidth = 4.2f, cap = StrokeCap.Round)
                            drawLine(strokeColor, Offset(size.width - 1f, 1f), Offset(1f, size.height - 1f), strokeWidth = 4.2f, cap = StrokeCap.Round)
                        } else {
                            drawLine(strokeColor, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = 4.2f, cap = StrokeCap.Round)
                            drawLine(strokeColor, Offset(size.width / 2f, 0f), Offset(size.width / 2f, size.height), strokeWidth = 4.2f, cap = StrokeCap.Round)
                        }
                    }
                }
            }
        }

        // Link Row: Tappable URL + Copy button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(LinkRowBgColor, LinkRowShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = shortUrl,
                color = if (ended) ScColors.Muted else ScColors.LinkColor,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clickable { onOpenUrl(item.url) }
            )
            Spacer(modifier = Modifier.width(8.dp))
            CopyButton(onClick = { onCopyUrl(item.url) })
        }

        // Your prize, when this giveaway's winners list includes your Steam account.
        if (!item.wonPrize.isNullOrEmpty()) {
            val wonPrize = item.wonPrize
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onCopyPrize(wonPrize) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(id = R.drawable.icon_trophy),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "You won: $wonPrize",
                    color = ScColors.WonCoral,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    // The whole skin name, wrapping as needed: a cut-off name is no use for finding it.
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                // Copies the skin name, like the link and promocode copy buttons.
                CopyButton(onClick = { onCopyPrize(wonPrize) })
            }
        }

        // Metrics Row: Prize Pool + Min Deposit + Tickets/People
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val prize = item.prizePool.ifBlank { "-" }
            // A quiz's prize is one line; a tap shows the full name, another tap folds it again.
            var showFullPrize by remember(item.url) { mutableStateOf(false) }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (isQuizView && prize != "-") Modifier.clickable { showFullPrize = !showFullPrize }.padding(vertical = 6.dp)
                        else Modifier
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (prize != "-") {
                    Image(
                        painter = painterResource(id = R.drawable.icon_trophy),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                }
                Text(
                    text = if (prize == "-") "–" else prize,
                    color = when {
                        prize == "-" -> ScColors.Muted
                        ended -> ScColors.Muted
                        isQuizView -> ScColors.TextSoft
                        else -> ScColors.PrizePink
                    },
                    fontSize = 12.5.sp,
                    fontWeight = if (!isQuizView && prize != "-") FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = if (isQuizView && showFullPrize) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!isQuizView) {
                val dep = item.minimumDeposit.ifBlank { "-" }
                Row(
                    modifier = Modifier.weight(0.85f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (dep != "-") {
                        Image(
                            painter = painterResource(id = R.drawable.icon_coin),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                    }
                    Text(
                        text = if (dep == "-") "–" else dep,
                        color = when {
                            dep == "-" -> ScColors.Muted
                            ended -> ScColors.mix(ScColors.Gold, ScColors.Muted, 0.6f)
                            else -> ScColors.Gold
                        },
                        fontSize = 12.5.sp,
                        fontWeight = if (dep != "-") FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }

            TicketOrPeopleCell(
                item = item,
                isQuizView = isQuizView,
                ended = ended,
                // Quizzes: only as wide as its text, so it sits at the card's right edge; the prize gets the rest.
                modifier = if (isQuizView) Modifier else Modifier.weight(1.1f)
            )
        }

        // Promocode Row (not applicable to Quizzes)
        if (!isQuizView) {
            val promo = item.promoCode.ifBlank { "-" }
            if (promo != "-") {
                val chipShape = chamferShape(7.dp)
                val edge = remember(ended) {
                    if (ended) ScColors.Line else ScColors.mix(ScColors.Line, ScColors.Cyan, 0.35f)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(chipShape)
                        .background(PromoRowBgColor)
                        .border(1.dp, edge, chipShape)
                        .clickable { onCopyPromo(promo) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = promo,
                        color = if (ended) fore else ScColors.PromoText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    CopyButton(onClick = { onCopyPromo(promo) })
                }
            }
        }
    }
}

@Composable
private fun TicketOrPeopleCell(
    item: GiveawayItem,
    isQuizView: Boolean,
    ended: Boolean,
    modifier: Modifier = Modifier
) {
    val value = item.ticket.ifBlank { "-" }
    if (isQuizView) {
        Text(
            text = if (value == "-") "–" else "$value people",
            color = if (value == "-" || ended) ScColors.Muted else ScColors.Text,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = modifier
        )
        return
    }
    val parsed = remember(value) { ScannerParsing.tryTicketNumbers(value) }
    val people = item.participants?.toLongOrNull()?.let { "%,d".format(java.util.Locale.US, it) + if (it == 1L) " person" else " people" }
    if (value == "-" || parsed == null || parsed.second <= 0L) {
        // No ticket limit on this giveaway: show how many people take part.
        val showPeople = value == "-" && people != null
        Text(
            text = if (showPeople) people.orEmpty() else if (value == "-") "–" else value,
            color = if (showPeople && !ended) ScColors.Text else ScColors.Muted,
            fontWeight = if (showPeople) FontWeight.Medium else FontWeight.Normal,
            fontSize = 12.5.sp,
            modifier = modifier
        )
        return
    }
    val (remaining, total) = parsed
    val tone = when {
        ended -> ScColors.Muted
        remaining < 100L -> ScColors.Danger
        remaining < 250L -> ScColors.Gold
        else -> ScColors.Lime
    }
    val fraction = (remaining.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
    val barBrush = remember(tone) {
        Brush.horizontalGradient(
            listOf(
                ScColors.mix(tone, ScColors.Bg, 0.25f),
                ScColors.mix(tone, Color.White, 0.25f)
            )
        )
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = value,
            color = tone,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(ProgressTrackShape)
                .background(ProgressTrackColor)
        ) {
            if (fraction > 0.02f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(5.dp)
                        .background(barBrush)
                )
            }
        }
        if (people != null) {
            Text(text = people, color = ScColors.Muted, fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
private fun DeadlineSubtitle(
    item: GiveawayItem,
    isQuizView: Boolean,
    isJoinedView: Boolean,
    isHistoryView: Boolean
) {
    val ended = item.status.equals("ended", ignoreCase = true)
    val today = remember { LocalDate.now() }
    val display = remember(item.deadline, item.status, item.endsAt, item.lastChecked, isQuizView, isJoinedView, isHistoryView) {
        if (isQuizView && ended) {
            val quizEnd = ScannerQuizzes.tryQuizEnd(item)
            if (quizEnd != null) {
                val localDate = quizEnd.atZone(ZoneId.systemDefault()).toLocalDate()
                val ago = DateUtils.daysBetween(localDate, today)
                val whenText = when {
                    ago <= 0L -> "ended today"
                    ago == 1L -> "ended yesterday"
                    else -> "$ago days ago"
                }
                return@remember Triple("${DateUtils.formatDisplayDateUpper(localDate)} · $whenText", if (ago <= 1L) ScColors.TextSoft else ScColors.Muted, false)
            }
        }
        var deadline = item.deadline.ifBlank { "-" }
        if ((isHistoryView || isJoinedView) && ended && deadline == "-") deadline = "Ended"
        val parsedDate = DateUtils.parseLocalDate(deadline)
        if (parsedDate != null) {
            deadline = DateUtils.formatDisplayDateUpper(parsedDate)
        }
        if (deadline == "-") {
            return@remember Triple(if (ended) "ENDED" else "–", ScColors.Muted, false)
        }
        val due = ScannerParsing.tryDeadlineDate(item, useHistoryFallback = false)
        if (!ended && due != null) {
            val days = DateUtils.daysBetween(today, due)
            val tone = when {
                days <= 2L -> ScColors.Danger
                days <= 7L -> ScColors.Gold
                else -> ScColors.Lime
            }
            val left = when {
                days < 0L -> "ending"
                days == 0L -> "ends today"
                days == 1L -> "ends tomorrow"
                else -> "in $days days"
            }
            Triple("$deadline · $left", tone, true)
        } else {
            Triple(deadline.uppercase(), if (ended) ScColors.Muted else ScColors.TextSoft, false)
        }
    }

    Text(
        text = display.first,
        color = display.second,
        fontSize = 11.5.sp,
        fontWeight = if (display.third) FontWeight.Medium else FontWeight.Normal,
        maxLines = 1
    )
}

@Composable
private fun CopyButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CopyButtonShape)
            .background(CopyBtnBgColor)
            .border(1.dp, CopyBtnBorderColor, CopyButtonShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(12.dp)) {
            val s = Stroke(width = 1.6.dp.toPx())
            drawRect(
                color = ScColors.TextSoft,
                topLeft = Offset(size.width * 0.28f, 0f),
                size = androidx.compose.ui.geometry.Size(size.width * 0.72f, size.height * 0.72f),
                style = s
            )
            drawLine(ScColors.TextSoft, Offset(0f, size.height * 0.28f), Offset(0f, size.height), strokeWidth = 1.6.dp.toPx())
            drawLine(ScColors.TextSoft, Offset(0f, size.height), Offset(size.width * 0.72f, size.height), strokeWidth = 1.6.dp.toPx())
        }
    }
}
