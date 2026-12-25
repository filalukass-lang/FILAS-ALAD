package com.alad.app.core.service

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.alad.app.R
import com.alad.app.core.locale.AppLanguageManager
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.ui.theme.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

// Text sampling is intentionally throttled; the control dock itself observes only
// discrete session states and does not subscribe to the live audio-amplitude stream.
private const val OVERLAY_SUBTITLE_SAMPLE_INTERVAL_MS = 50L
private const val OVERLAY_SOURCE_SAMPLE_INTERVAL_MS = 180L
private const val FLOATING_CAPTION_MAX_LINES = 2

class OverlayWidgetService : LifecycleService() {

    companion object {
        val isWidgetActive = MutableStateFlow(false)
    }

    private lateinit var windowManager: WindowManager
    private lateinit var controllerComposeView: ComposeView
    private lateinit var subtitleComposeView: ComposeView

    private var controllerParams: WindowManager.LayoutParams? = null
    private var subtitleParams: WindowManager.LayoutParams? = null
    private var isSubtitleViewAttached = false

    private val savedStateRegistryOwner by lazy { ServiceSavedStateRegistryOwner(this) }
    private val viewModelStoreOwner by lazy { ServiceViewModelStoreOwner() }

    override fun onCreate() {
        super.onCreate()
        isWidgetActive.value = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. Controller Pill Window Params (Top-left draggable)
        controllerParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            // Compact control dock sits on the right edge, out of the usual game HUD.
            gravity = Gravity.TOP or Gravity.END
            x = 12
            y = 240
        }

        // 2. Subtitle Window Params (Bottom-center draggable)
        subtitleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = 100
        }

        // Setup Controller ComposeView
        controllerComposeView = ComposeView(AppLanguageManager.wrap(this)).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                ALADTheme {
                    FloatingControllerCapsule(
                        onDrag = { dx, dy ->
                            controllerParams?.let { params ->
                                updateDraggedOverlay(
                                    view = controllerComposeView,
                                    params = params,
                                    deltaX = dx,
                                    deltaY = dy,
                                    bottomAnchored = false,
                                    rightAnchored = true
                                )
                            }
                        },
                        onClose = { stopSelf() },
                        onToggle = { isCurrentlyRunning ->
                            if (isCurrentlyRunning) {
                                val intent = Intent(this@OverlayWidgetService, AudioDubbingForegroundService::class.java).apply {
                                    action = AudioDubbingForegroundService.ACTION_STOP
                                }
                                startService(intent)
                            } else {
                                val intent = Intent(this@OverlayWidgetService, com.alad.app.TransparentCaptureActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                startActivity(intent)
                            }
                        }
                    )
                }
            }
        }
        controllerComposeView.setViewTreeLifecycleOwner(this)
        controllerComposeView.setViewTreeSavedStateRegistryOwner(savedStateRegistryOwner)
        controllerComposeView.setViewTreeViewModelStoreOwner(viewModelStoreOwner)

        // Setup Subtitle ComposeView
        subtitleComposeView = ComposeView(AppLanguageManager.wrap(this)).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            visibility = View.GONE
            setContent {
                ALADTheme {
                    FloatingCinemaSubtitles(
                        onDrag = { dx, dy ->
                            subtitleParams?.let { params ->
                                updateDraggedOverlay(
                                    view = subtitleComposeView,
                                    params = params,
                                    deltaX = dx,
                                    deltaY = dy,
                                    bottomAnchored = true
                                )
                            }
                        },
                        onDismiss = {
                            DubbingSessionRepository.setSubtitleOverlayVisibility(false)
                        }
                    )
                }
            }
        }
        subtitleComposeView.setViewTreeLifecycleOwner(this)
        subtitleComposeView.setViewTreeSavedStateRegistryOwner(savedStateRegistryOwner)
        subtitleComposeView.setViewTreeViewModelStoreOwner(viewModelStoreOwner)

        // Attach controller and subtitle view to WindowManager
        windowManager.addView(controllerComposeView, controllerParams)
        try {
            windowManager.addView(subtitleComposeView, subtitleParams)
            isSubtitleViewAttached = true
        } catch (e: Exception) {
            android.util.Log.e("OverlayWidgetService", "Error initially attaching subtitle view", e)
        }

        // Dynamically toggle subtitle visibility and touchability based on session state
        lifecycleScope.launch {
            combine(
                DubbingSessionRepository.isDubbingRunning,
                DubbingSessionRepository.isSubtitleOverlayVisible
            ) { isRunning, isVisible ->
                isRunning && isVisible
            }.collect { shouldShowSubtitles ->
                if (!isSubtitleViewAttached) return@collect
                subtitleParams?.let { params ->
                    if (shouldShowSubtitles) {
                        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        subtitleComposeView.visibility = View.VISIBLE
                    } else {
                        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        subtitleComposeView.visibility = View.GONE
                    }
                    try {
                        windowManager.updateViewLayout(subtitleComposeView, params)
                    } catch (e: Exception) {
                        android.util.Log.e("OverlayWidgetService", "Error updating subtitle layout", e)
                    }
                }
            }
        }
    }

    private fun updateDraggedOverlay(
        view: View,
        params: WindowManager.LayoutParams,
        deltaX: Float,
        deltaY: Float,
        bottomAnchored: Boolean,
        rightAnchored: Boolean = false
    ) {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)

        val viewWidth = view.width.takeIf { it > 0 } ?: view.measuredWidth
        val viewHeight = view.height.takeIf { it > 0 } ?: view.measuredHeight

        if (bottomAnchored) {
            val maxHorizontalOffset = ((metrics.widthPixels - viewWidth) / 2).coerceAtLeast(0)
            val maxVerticalOffset = (metrics.heightPixels - viewHeight - 20).coerceAtLeast(20)
            params.x = (params.x + deltaX.toInt()).coerceIn(-maxHorizontalOffset, maxHorizontalOffset)
            // With bottom gravity, a larger y moves the panel upward.
            params.y = (params.y - deltaY.toInt()).coerceIn(20, maxVerticalOffset)
        } else {
            val maxX = (metrics.widthPixels - viewWidth).coerceAtLeast(0)
            val maxY = (metrics.heightPixels - viewHeight).coerceAtLeast(0)
            // With END gravity, moving right reduces the positive edge inset.
            params.x = if (rightAnchored) {
                (params.x - deltaX.toInt()).coerceIn(0, maxX)
            } else {
                (params.x + deltaX.toInt()).coerceIn(0, maxX)
            }
            params.y = (params.y + deltaY.toInt()).coerceIn(0, maxY)
        }

        try {
            windowManager.updateViewLayout(view, params)
        } catch (e: Exception) {
            android.util.Log.w("OverlayWidgetService", "Could not move floating overlay", e)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isWidgetActive.value = false
        if (::controllerComposeView.isInitialized) {
            try { windowManager.removeView(controllerComposeView) } catch (_: Exception) {}
        }
        if (isSubtitleViewAttached && ::subtitleComposeView.isInitialized) {
            try { windowManager.removeView(subtitleComposeView) } catch (_: Exception) {}
            isSubtitleViewAttached = false
        }
    }
}

@Composable
fun FloatingControllerCapsule(
    onDrag: (Float, Float) -> Unit,
    onClose: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    val isRunning by DubbingSessionRepository.isDubbingRunning.collectAsState()
    val isSubtitleVisible by DubbingSessionRepository.isSubtitleOverlayVisible.collectAsState()
    val isDubbingMuted by DubbingSessionRepository.isDubbingMuted.collectAsState()
    var isExpanded by remember { mutableStateOf(false) }

    // Default to the tiny logo so the game/video is never covered by the controls.
    // The logo is also the drag handle and the expand/collapse switch.
    if (!isExpanded) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(Color(0xF0151B24))
                .border(
                    BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                    shape = CircleShape
                )
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount.x, dragAmount.y)
                    }
                }
                .clickable { isExpanded = true }
        ) {
            Text(
                text = "V",
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 8.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (isRunning) Color(0xFF43D6C5) else Color(0xFF85909E))
            )
        }
    } else {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(17.dp))
                .background(Color(0xF0151B24))
                .border(
                    BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                    shape = RoundedCornerShape(17.dp)
                )
                .padding(horizontal = 5.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Tap the small VOXO mark to collapse; drag this same area to move the dock.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(Color(0xFF202B38))
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount.x, dragAmount.y)
                        }
                    }
                    .clickable { isExpanded = false }
            ) {
                Text(
                    text = "V",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 5.dp, end = 5.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (isRunning) Color(0xFF43D6C5) else Color(0xFF85909E))
                )
            }

            FloatingDockButton(
                icon = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                description = stringResource(if (isRunning) R.string.btn_stop else R.string.btn_start),
                tint = Color.White,
                background = if (isRunning) Color(0xFF873B49) else Color(0xFF176B72),
                onClick = { onToggle(isRunning) }
            )

            if (isRunning) {
                FloatingDockButton(
                    icon = if (isDubbingMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    description = stringResource(
                        if (isDubbingMuted) R.string.overlay_audio_enable else R.string.overlay_audio_mute
                    ),
                    tint = if (isDubbingMuted) Color(0xFFFFA1A9) else Color.White,
                    background = if (isDubbingMuted) Color(0xFF532D39) else Color(0xFF293644),
                    onClick = { DubbingSessionRepository.toggleDubbingMute() }
                )

                FloatingDockButton(
                    icon = if (isSubtitleVisible) Icons.Default.Subtitles else Icons.Default.VisibilityOff,
                    description = stringResource(
                        if (isSubtitleVisible) R.string.overlay_subtitles_hide else R.string.overlay_subtitles_show
                    ),
                    tint = if (isSubtitleVisible) Color(0xFF78E5DC) else Color(0xFFB5BFCA),
                    background = if (isSubtitleVisible) Color(0xFF174A4D) else Color(0xFF293644),
                    onClick = { DubbingSessionRepository.toggleSubtitleOverlayVisibility() }
                )
            }

            FloatingDockButton(
                icon = Icons.Default.Close,
                description = stringResource(R.string.close_widget_description),
                tint = Color(0xFFABB5C1),
                background = Color(0xFF242B35),
                onClick = onClose
            )
        }
    }
}

@Composable
private fun FloatingDockButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    background: Color,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(background)
            .clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
fun FloatingCinemaSubtitles(
    onDrag: (Float, Float) -> Unit,
    onDismiss: () -> Unit
) {
    val overlayVisible by DubbingSessionRepository.isSubtitleOverlayVisible.collectAsState()
    val dubbingRunning by DubbingSessionRepository.isDubbingRunning.collectAsState()
    val connectionStatus by DubbingSessionRepository.connectionStatus.collectAsState()

    // The Window remains attached for instant re-show, but its hidden content
    // releases live text collectors to avoid invisible Compose work.
    if (!overlayVisible || !dubbingRunning) return

    val showDualSubtitles by DubbingSessionRepository.showDualSubtitles.collectAsState()
    val translatedTextFlow = remember {
        DubbingSessionRepository.floatingSubtitleText.sample(OVERLAY_SUBTITLE_SAMPLE_INTERVAL_MS)
    }
    // Do not collect or sample the source-caption stream when dual captions are off.
    val sourceTextFlow = remember(showDualSubtitles) {
        if (showDualSubtitles) {
            DubbingSessionRepository.liveSourceSubtitleText.sample(OVERLAY_SOURCE_SAMPLE_INTERVAL_MS)
        } else {
            flowOf("")
        }
    }
    val liveSubtitleText by translatedTextFlow.collectAsState(
        initial = DubbingSessionRepository.floatingSubtitleText.value
    )
    val liveSourceSubtitleText by sourceTextFlow.collectAsState(
        initial = if (showDualSubtitles) DubbingSessionRepository.liveSourceSubtitleText.value else ""
    )
    val pageNumber by DubbingSessionRepository.floatingSubtitlePageNumber.collectAsState()
    val pageCount by DubbingSessionRepository.floatingSubtitlePageCount.collectAsState()
    var sourceExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(liveSourceSubtitleText.isEmpty()) {
        if (liveSourceSubtitleText.isEmpty()) sourceExpanded = false
    }

    Box(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .widthIn(min = 240.dp, max = 340.dp)
            .clip(RoundedCornerShape(12.dp))
            // A subtitle-style dark scrim is cheaper to draw than the former
            // animated gradient card and keeps text readable over bright games.
            .background(Color(0xE6000000))
            .border(
                BorderStroke(0.8.dp, Color.White.copy(alpha = 0.18f)),
                shape = RoundedCornerShape(12.dp)
            )
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x, dragAmount.y)
                }
            }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (liveSubtitleText.isNotEmpty()) NeonCyan else Color.White.copy(alpha = 0.45f))
                )
                Text(
                    text = "VOXO",
                    color = Color.White.copy(alpha = 0.58f),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.weight(1f))

                if (pageCount > 1) {
                    Text(
                        text = "$pageNumber/$pageCount",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .clickable { onDismiss() }
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.hide_subtitles_description),
                        tint = Color.White.copy(alpha = 0.65f),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            // In offline mode, show a compact diagnostic while no Czech caption is
            // available yet. Online overlay presentation remains unchanged.
            val offlineFailure = connectionStatus.startsWith("Offline error", ignoreCase = true) ||
                connectionStatus.startsWith("Offline setup failed", ignoreCase = true)
            if (offlineFailure ||
                (liveSubtitleText.isEmpty() && connectionStatus.startsWith("Offline", ignoreCase = true))) {
                Text(
                    text = connectionStatus,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(top = 3.dp)
                )
            }

            if (showDualSubtitles && liveSourceSubtitleText.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 3.dp, bottom = if (liveSubtitleText.isNotEmpty()) 5.dp else 0.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .clickable { sourceExpanded = !sourceExpanded }
                        .padding(horizontal = 2.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "EN",
                        color = NeonCyan.copy(alpha = 0.9f),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = liveSourceSubtitleText,
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = if (sourceExpanded) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (sourceExpanded) "−" else "+",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 5.dp)
                    )
                }
            }

            if (liveSubtitleText.isNotEmpty()) {
                Text(
                    text = liveSubtitleText,
                    color = Color.White,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = FLOATING_CAPTION_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (showDualSubtitles && liveSourceSubtitleText.isNotEmpty()) 0.dp else 2.dp)
                )
            }
        }
    }
}
