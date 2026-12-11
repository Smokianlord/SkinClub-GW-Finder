package com.smokianlord.skinclubgwfinder.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smokianlord.skinclubgwfinder.R
import com.smokianlord.skinclubgwfinder.ui.theme.ScColors
import com.smokianlord.skinclubgwfinder.ui.theme.SkinClubBackdrop
import com.smokianlord.skinclubgwfinder.ui.theme.chamferShape
import kotlinx.coroutines.delay

@Composable
fun StartupSplashOverlay(
    visible: Boolean,
    dataReady: Boolean,
    onFinished: () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        exit = fadeOut(animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)) +
            scaleOut(targetScale = 1.04f, animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing))
    ) {
        val entrance = remember { Animatable(0f) }
        val textEntrance = remember { Animatable(0f) }
        val progressAnim = remember { Animatable(0.08f) }
        val sheenAnim = remember { Animatable(0f) }

        val infinite = rememberInfiniteTransition(label = "splashAura")
        val orbitDeg by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "orbitDeg"
        )
        val pulse by infinite.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse"
        )

        LaunchedEffect(Unit) {
            entrance.animateTo(1f, animationSpec = tween(durationMillis = 440, easing = FastOutSlowInEasing))
        }
        LaunchedEffect(Unit) {
            delay(110)
            textEntrance.animateTo(1f, animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing))
        }
        LaunchedEffect(Unit) {
            delay(200)
            sheenAnim.animateTo(1f, animationSpec = tween(durationMillis = 620, easing = FastOutSlowInEasing))
        }

        // Smoothly drive progress bar and wait at least a brief premium showcase beat plus data readiness.
        LaunchedEffect(dataReady) {
            if (!dataReady) {
                progressAnim.animateTo(0.76f, animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing))
            } else {
                progressAnim.animateTo(1f, animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing))
                delay(180)
                onFinished()
            }
        }

        // Guard timeout so even an unusual IO delay can never strand the splash overlay.
        LaunchedEffect(Unit) {
            delay(2200)
            onFinished()
        }

        val emblemShape = chamferShape(20.dp)
        val badgeShape = chamferShape(7.dp)
        val emblemScale = 0.80f + 0.20f * entrance.value
        val titleAlpha = textEntrance.value
        val titleSlideY = ((1f - textEntrance.value) * 14f).dp

        val emblemGradient = remember {
            Brush.linearGradient(
                listOf(Color(0xFF28204B), Color(0xFF15122D))
            )
        }
        val borderGradient = remember {
            Brush.linearGradient(
                listOf(
                    ScColors.Hot.copy(alpha = 0.9f),
                    ScColors.Pink.copy(alpha = 0.9f),
                    ScColors.Cyan.copy(alpha = 0.85f)
                )
            )
        }
        val progressGradient = remember {
            Brush.horizontalGradient(
                listOf(ScColors.Hot, ScColors.Pink, ScColors.Cyan)
            )
        }
        val titleAnnotated = remember {
            buildAnnotatedString {
                withStyle(SpanStyle(color = ScColors.Text, fontWeight = FontWeight.Black)) {
                    append("SKINCLUB ")
                }
                withStyle(SpanStyle(color = ScColors.Pink, fontWeight = FontWeight.Black)) {
                    append("GW FINDER")
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (dataReady && entrance.value > 0.7f) onFinished()
                }
        ) {
            SkinClubBackdrop()

            // Ambient cyber-neon center aura + subtle technical reticle
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val boxCenter = Offset(size.width * 0.5f, size.height * 0.5f)
                        val coreRadius = size.minDimension * 0.42f
                        val haloRadius = size.minDimension * 0.28f
                        val coreBrush = Brush.radialGradient(
                            colors = listOf(
                                ScColors.Pink.copy(alpha = 0.22f),
                                ScColors.Violet.copy(alpha = 0.14f),
                                Color.Transparent
                            ),
                            center = boxCenter,
                            radius = coreRadius
                        )
                        val cyanHalo = Brush.radialGradient(
                            colors = listOf(
                                ScColors.Cyan.copy(alpha = 0.10f),
                                Color.Transparent
                            ),
                            center = boxCenter,
                            radius = haloRadius
                        )
                        onDrawBehind {
                            drawCircle(brush = coreBrush, center = boxCenter, radius = coreRadius * pulse)
                            drawCircle(brush = cyanHalo, center = boxCenter, radius = haloRadius)
                        }
                    }
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.weight(1.05f))

                // Orbital cyber ring + glowing chamfered glass gift emblem
                val orbitBrush = remember {
                    Brush.sweepGradient(
                        listOf(
                            Color.Transparent,
                            ScColors.Hot.copy(alpha = 0.9f),
                            ScColors.Pink,
                            ScColors.Cyan,
                            Color.Transparent
                        )
                    )
                }
                Box(
                    modifier = Modifier
                        .size(144.dp)
                        .scale(emblemScale),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val stroke = 2.4.dp.toPx()
                        val ringRadius = size.minDimension / 2f - 4.dp.toPx()
                        drawCircle(
                            color = ScColors.LineStrong.copy(alpha = 0.35f),
                            radius = ringRadius,
                            style = Stroke(width = 1.dp.toPx())
                        )
                        rotate(orbitDeg) {
                            drawArc(
                                brush = orbitBrush,
                                startAngle = 0f,
                                sweepAngle = 210f,
                                useCenter = false,
                                topLeft = Offset(4.dp.toPx(), 4.dp.toPx()),
                                size = Size(size.width - 8.dp.toPx(), size.height - 8.dp.toPx()),
                                style = Stroke(width = stroke, cap = StrokeCap.Round)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(104.dp)
                            .clip(emblemShape)
                            .background(emblemGradient)
                            .border(1.4.dp, borderGradient, emblemShape),
                        contentAlignment = Alignment.Center
                    ) {
                        // Specular sweep light
                        val sheen = sheenAnim.value
                        if (sheen in 0.02f..0.98f) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val x = -size.width * 0.6f + sheen * size.width * 2.2f
                                drawLine(
                                    brush = Brush.linearGradient(
                                        listOf(
                                            Color.Transparent,
                                            Color.White.copy(alpha = 0.22f),
                                            Color.Transparent
                                        ),
                                        start = Offset(x - 28f, 0f),
                                        end = Offset(x + 28f, size.height)
                                    ),
                                    start = Offset(x - 42f, 0f),
                                    end = Offset(x + 42f, size.height),
                                    strokeWidth = 36f
                                )
                            }
                        }

                        Image(
                            painter = painterResource(id = R.drawable.app_brand_gift),
                            contentDescription = "SkinClub GW Finder",
                            modifier = Modifier.size(66.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                // Staggered typography reveal
                Column(
                    modifier = Modifier
                        .alpha(titleAlpha)
                        .padding(top = titleSlideY),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = titleAnnotated,
                        fontSize = 22.sp,
                        letterSpacing = 1.6.sp
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .clip(badgeShape)
                            .background(ScColors.Surface.copy(alpha = 0.85f))
                            .border(1.dp, ScColors.Cyan.copy(alpha = 0.42f), badgeShape)
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "MOBILE EDITION  ·  v2.5.0",
                            color = ScColors.PromoText,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1.15f))

                // Bottom sleek neon telemetry progress indicator
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 34.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (dataReady) ScColors.Lime else ScColors.Cyan)
                        )
                        Text(
                            text = if (dataReady) "ENGINE READY" else "SYNCING PROFILES & GIVEAWAYS...",
                            color = if (dataReady) ScColors.Lime else ScColors.TextSoft,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .width(204.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(50))
                            .background(ScColors.Surface2)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progressAnim.value.coerceIn(0.05f, 1f))
                                .clip(RoundedCornerShape(50))
                                .background(progressGradient)
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "WIRELESS WI-FI SYNC  ·  REALTIME SCANNER",
                        color = ScColors.Muted.copy(alpha = 0.8f),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.5.sp
                    )
                }
            }
        }
    }
}
