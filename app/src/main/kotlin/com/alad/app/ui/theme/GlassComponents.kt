package com.alad.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.alad.app.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Slow, low-contrast aurora motion over the original deep-blue palette.
 * Drawn on one Canvas so it stays lightweight and never intercepts touches.
 */
@Composable
fun AmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF052440),
            Color(0xFF0A3152),
            Color(0xFF062642)
        )
    )
    val motion = rememberInfiniteTransition(label = "voxo_ambient_motion")
    val phase by motion.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(28000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ambient_phase"
    )
    val secondaryPhase by motion.animateFloat(
        initialValue = (Math.PI * 2.0).toFloat(),
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(36000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ambient_secondary_phase"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.maxDimension * 0.78f
            val p1 = phase.toDouble()
            val p2 = secondaryPhase.toDouble()
            val firstCenter = Offset(
                x = size.width * (0.18f + 0.10f * sin(p1).toFloat()),
                y = size.height * (0.18f + 0.07f * cos(p1 * 0.8).toFloat())
            )
            val secondCenter = Offset(
                x = size.width * (0.84f + 0.10f * cos(p2).toFloat()),
                y = size.height * (0.72f + 0.10f * sin(p2 * 0.75).toFloat())
            )

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF42C6EA).copy(alpha = 0.18f),
                        Color(0xFF1883B4).copy(alpha = 0.07f),
                        Color.Transparent
                    ),
                    center = firstCenter,
                    radius = radius
                ),
                radius = radius,
                center = firstCenter
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF477FE8).copy(alpha = 0.15f),
                        Color(0xFF294F9B).copy(alpha = 0.06f),
                        Color.Transparent
                    ),
                    center = secondCenter,
                    radius = radius
                ),
                radius = radius,
                center = secondCenter
            )
        }
        content()
    }
}

/**
 * Liquid-glass surface with a restrained press response for tappable cards.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(26.dp),
    backgroundColor: Color = LiquidGlassSurface,
    borderColor: Color = Color.White,
    borderAlpha: Float = 0.28f,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressed = onClick != null && isPressed

    val pressProgress by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(150),
        label = "glass_card_press"
    )
    val cardScale by animateFloatAsState(
        targetValue = if (pressed) 0.988f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "glass_card_scale"
    )
    val animatedBorderColor by animateColorAsState(
        targetValue = if (pressed) NeonCyan else borderColor,
        animationSpec = tween(170),
        label = "glass_card_border"
    )
    val animatedSurfaceColor by animateColorAsState(
        targetValue = if (pressed) Color(0xFF174766) else backgroundColor,
        animationSpec = tween(170),
        label = "glass_card_surface"
    )

    val glassBrush = Brush.verticalGradient(
        colors = listOf(
            animatedSurfaceColor.copy(alpha = 0.88f),
            animatedSurfaceColor.copy(alpha = 0.52f)
        )
    )
    val activeBorderAlpha = (borderAlpha + 0.20f * pressProgress).coerceIn(0f, 0.88f)
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            animatedBorderColor.copy(alpha = activeBorderAlpha),
            NeonCyan.copy(alpha = activeBorderAlpha * 0.48f),
            borderColor.copy(alpha = activeBorderAlpha * 0.12f)
        ),
        start = Offset(0f, 0f),
        end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
    )
    val clickableModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .scale(cardScale)
            .clip(shape)
            .then(clickableModifier)
            .background(glassBrush)
            .border(BorderStroke(1.2.dp, borderBrush), shape = shape)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.40f + 0.22f * pressProgress),
                            Color.Transparent
                        )
                    )
                )
        )
        content()
    }
}

/**
 * Selectable glass pill with a short scale and color flash on touch.
 */
@Composable
fun LiquidGlassPill(
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressProgress by animateFloatAsState(
        targetValue = if (onClick != null && isPressed) 1f else 0f,
        animationSpec = tween(130),
        label = "glass_pill_press"
    )
    val pillScale by animateFloatAsState(
        targetValue = if (onClick != null && isPressed) 0.97f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "glass_pill_scale"
    )
    val accent = if (isSelected || pressProgress > 0f) NeonCyan else Color.White
    val pillBg = if (isSelected || pressProgress > 0f) {
        Brush.horizontalGradient(
            listOf(
                NeonCyan.copy(alpha = 0.22f + 0.10f * pressProgress),
                NeonBlue.copy(alpha = 0.12f + 0.08f * pressProgress)
            )
        )
    } else {
        Brush.horizontalGradient(
            listOf(Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.03f))
        )
    }
    val borderBrush = Brush.horizontalGradient(
        listOf(
            accent.copy(alpha = if (isSelected) 0.8f else 0.22f + 0.48f * pressProgress),
            NeonBlue.copy(alpha = if (isSelected) 0.4f else 0.06f + 0.24f * pressProgress)
        )
    )
    val clickableModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .scale(pillScale)
            .clip(shape)
            .then(clickableModifier)
            .background(pillBg)
            .border(BorderStroke(1.dp, borderBrush), shape = shape)
    ) {
        content()
    }
}

/**
 * Glassmorphic circular icon button with a visible cyan press flash.
 */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = TextPrimary,
    size: Dp = 44.dp
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressProgress by animateFloatAsState(
        targetValue = if (isPressed) 1f else 0f,
        animationSpec = tween(120),
        label = "glass_icon_press"
    )
    val buttonScale by animateFloatAsState(
        targetValue = if (isPressed) 0.91f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "glass_icon_scale"
    )
    val iconTint by animateColorAsState(
        targetValue = if (isPressed) NeonCyan else tint,
        animationSpec = tween(120),
        label = "glass_icon_tint"
    )

    Box(
        modifier = modifier
            .size(size)
            .scale(buttonScale)
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.12f + 0.12f * pressProgress),
                        NeonCyan.copy(alpha = 0.04f + 0.18f * pressProgress)
                    )
                )
            )
            .border(
                BorderStroke(
                    1.dp,
                    Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.35f + 0.45f * pressProgress),
                            NeonCyan.copy(alpha = 0.05f + 0.58f * pressProgress)
                        )
                    )
                ),
                shape = CircleShape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(size * 0.5f)
        )
    }
}

/**
 * Modern Status Card with live pulsing glowing halo, state badge pill, and smooth typography.
 */
@Composable
fun StatusBadge(
    isConnected: Boolean,
    statusText: String,
    modifier: Modifier = Modifier
) {
    val glowColor = if (isConnected) NeonCyan else Color(0xFF64748B)

    val infiniteTransition = rememberInfiniteTransition(label = "status_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isConnected) 1.8f else 1.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isConnected) 900 else 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scale"
    )

    GlassCard(
        modifier = modifier,
        shape = RoundedCornerShape(30.dp),
        backgroundColor = if (isConnected) Color(0xA51A4B6D) else Color(0x99143D5D),
        borderColor = if (isConnected) NeonCyan else Color.White,
        borderAlpha = if (isConnected) 0.40f else 0.12f
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Pulsing Outer Halo
                    Box(
                        modifier = Modifier
                            .size((12 * pulseScale).dp)
                            .clip(CircleShape)
                            .background(glowColor.copy(alpha = if (isConnected) 0.35f else 0.15f))
                    )
                    // Core Dot
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(glowColor)
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column {
                    Text(
                        text = stringResource(R.string.system_status),
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = if (isConnected) Color.White else TextSecondary,
                            fontSize = 15.sp
                        )
                    )
                }
            }

            // Dynamic State Badge Pill
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isConnected) NeonCyan.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.08f))
                    .border(
                        BorderStroke(
                            1.dp,
                            if (isConnected) NeonCyan.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.15f)
                        ),
                        RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (isConnected) "LIVE" else "IDLE",
                    color = if (isConnected) NeonCyan else TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
            }
        }
    }
}
