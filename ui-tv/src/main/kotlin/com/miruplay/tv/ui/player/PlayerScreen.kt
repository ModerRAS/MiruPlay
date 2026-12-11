@file:Suppress("UnsafeOptInUsageError")

package com.miruplay.tv.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.CaptioningManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoFilter
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnAttach
import androidx.core.view.doOnLayout
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.common.Player
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import androidx.annotation.LayoutRes
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.miruplay.tv.core.common.UiText
import com.miruplay.tv.model.PlaybackSource
import com.miruplay.tv.model.PlaybackState
import com.miruplay.tv.model.PLAYBACK_SEEK_BACK_SECONDS
import com.miruplay.tv.model.PLAYBACK_SEEK_FORWARD_SECONDS
import com.miruplay.tv.model.PlaybackRenderBackend
import com.miruplay.tv.model.SubtitleTrack
import com.miruplay.tv.model.VideoSignalDescriptor
import com.miruplay.tv.model.ToneMappingProfilePreset
import com.miruplay.tv.model.ToneMappingRuleSet
import com.miruplay.tv.model.PlaybackTimingConventions
import com.miruplay.tv.model.formatPlaybackPosition
import com.miruplay.tv.model.pictureOsdMenuTitleLabel
import com.miruplay.tv.model.pictureSaveDefaultForFormatLabel
import com.miruplay.tv.model.pictureSessionOverrideLabel
import com.miruplay.tv.core.common.uiText
import com.miruplay.tv.ui.common.resolve
import com.miruplay.tv.model.playbackBackendLabel
import com.miruplay.tv.model.playbackAudioMenuTitle
import com.miruplay.tv.model.playbackAudioOptionLabel
import com.miruplay.tv.model.playbackAudioTrackCountLabel
import com.miruplay.tv.model.playbackBackLabel
import com.miruplay.tv.model.playbackBackToDetailsLabel
import com.miruplay.tv.model.playbackErrorTitle
import com.miruplay.tv.model.playbackLocalSourceLabel
import com.miruplay.tv.model.playbackPauseLabel
import com.miruplay.tv.model.playbackPlayLabel
import com.miruplay.tv.model.playbackRetryLabel
import com.miruplay.tv.model.playbackSeekBackLabel
import com.miruplay.tv.model.playbackSeekForwardLabel
import com.miruplay.tv.model.playbackSpeedChipLabel
import com.miruplay.tv.model.playbackSpeedMenuTitle
import com.miruplay.tv.model.playbackSpeedOptions
import com.miruplay.tv.model.playbackSpeedValueLabel
import com.miruplay.tv.model.playbackSubtitleCountLabel
import com.miruplay.tv.model.playbackSubtitleOffLabel
import com.miruplay.tv.model.playbackSubtitleOptionLabel
import com.miruplay.tv.model.playbackSubtitlesMenuTitle
import com.miruplay.tv.model.toneMappingPresetLabel
import com.miruplay.tv.model.toneMappingPresetOptions
import com.miruplay.tv.design.MiruPlayInputIntent
import com.miruplay.tv.design.MiruPlayPlaybackInputAction
import com.miruplay.tv.design.allowsPlayerRemoteRepeat
import com.miruplay.tv.design.isDedicatedPlayerRemoteIntent
import com.miruplay.tv.design.shouldRefreshTvPlaybackControls
import com.miruplay.tv.design.tvPlaybackOverlayAction
import com.miruplay.tv.ui.components.EpisodeVersionDialog
import com.miruplay.tv.ui.components.rememberInitialFocusHandle
import androidx.compose.ui.res.stringResource
import com.miruplay.tv.ui.tv.R
import com.miruplay.tv.ui.components.toMiruPlayInputIntent
import com.miruplay.tv.ui.components.tvActivateKeyEvent
import com.miruplay.tv.player.AudioTrack
import com.miruplay.tv.player.LibassSubtitleSurfaceView
import com.miruplay.tv.ui.theme.AnimeRed
import com.miruplay.tv.ui.theme.DarkSurface
import com.miruplay.tv.ui.theme.FocusBorder
import com.miruplay.tv.ui.theme.TextPrimary
import com.miruplay.tv.ui.theme.TextSecondary
import com.miruplay.tv.ui.theme.TvTypography
import kotlinx.coroutines.delay

private const val STANDARD_DEBUG_CAPTURE_MIN_POSITION_MS = 5_000L
private const val STANDARD_DEBUG_CAPTURE_RETRY_INTERVAL_MS = 1_500L
private const val PLAYER_EXIT_CONFIRMATION_WINDOW_MS = 2_000L

internal fun subtitleCaptionStyle(
    baseStyle: CaptionStyleCompat,
    transparentBackground: Boolean,
): CaptionStyleCompat {
    val needsDefaultOutline = baseStyle.edgeType == CaptionStyleCompat.EDGE_TYPE_NONE
    if (!transparentBackground && !needsDefaultOutline) return baseStyle
    return CaptionStyleCompat(
        baseStyle.foregroundColor,
        if (transparentBackground) android.graphics.Color.TRANSPARENT else baseStyle.backgroundColor,
        baseStyle.windowColor,
        if (needsDefaultOutline) CaptionStyleCompat.EDGE_TYPE_OUTLINE else baseStyle.edgeType,
        if (needsDefaultOutline) android.graphics.Color.BLACK else baseStyle.edgeColor,
        baseStyle.typeface,
    )
}

private fun resolveSubtitleCaptionStyle(
    context: Context,
    transparentBackground: Boolean,
): CaptionStyleCompat {
    val captioningManager = context.getSystemService(CaptioningManager::class.java)
    val baseStyle = captioningManager
        ?.takeIf { it.isEnabled }
        ?.userStyle
        ?.let(CaptionStyleCompat::createFromCaptionStyle)
        ?: CaptionStyleCompat.DEFAULT
    return subtitleCaptionStyle(baseStyle, transparentBackground)
}

internal fun installLibassSubtitleOverlay(view: PlayerView): LibassSubtitleSurfaceView {
    val contentFrame = view.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_content_frame)
    contentFrame.childrenSequence()
        .filterIsInstance<LibassSubtitleSurfaceView>()
        .firstOrNull()
        ?.let { return it }
    return LibassSubtitleSurfaceView(view.context).also { overlay ->
        contentFrame.addView(
            overlay,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        overlay.bringToFront()
    }
}

internal fun releaseLibassSubtitleOverlay(view: PlayerView) {
    val contentFrame = view.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_content_frame)
    contentFrame.childrenSequence()
        .filterIsInstance<LibassSubtitleSurfaceView>()
        .toList()
        .forEach { overlay ->
            overlay.unbind()
            contentFrame.removeView(overlay)
        }
}

private fun ViewGroup.childrenSequence(): Sequence<android.view.View> =
    (0 until childCount).asSequence().map(::getChildAt)

internal fun releasePlayerView(view: PlayerView, current: PlayerView?): PlayerView? {
    releaseLibassSubtitleOverlay(view)
    view.player = null
    return current.takeUnless { it === view }
}

internal fun subtitleBottomPaddingFraction(controlsVisible: Boolean): Float =
    if (controlsVisible) 0.20f else SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION

private fun PlayerView.applySubtitlePreferences(
    controlsVisible: Boolean,
    transparentBackground: Boolean,
) {
    subtitleView?.apply {
        setBottomPaddingFraction(subtitleBottomPaddingFraction(controlsVisible))
        setStyle(resolveSubtitleCaptionStyle(context, transparentBackground))
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(
    playbackSource: PlaybackSource,
    onNavigateBack: () -> Unit,
) {
    remember(playbackSource) {
        Log.i(
            "PlayerScreen",
            "Startup trace: composable_enter source=${playbackSource.mediaSourceId} uri=${playbackSource.uri}",
        )
        true
    }
    val viewModel: PlayerViewModel = hiltViewModel()
    remember(playbackSource, viewModel) {
        Log.i(
            "PlayerScreen",
            "Startup trace: viewModel_resolved source=${playbackSource.mediaSourceId} viewModel=${viewModel::class.java.simpleName}",
        )
        true
    }
    PlayerScreenContent(
        playbackSource = playbackSource,
        onNavigateBack = onNavigateBack,
        viewModel = viewModel,
    )
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PlayerScreenContent(
    playbackSource: PlaybackSource,
    onNavigateBack: () -> Unit,
    viewModel: PlayerViewModel,
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val activePlaybackSource by viewModel.activePlaybackSource.collectAsStateWithLifecycle()
    val pendingNextEpisode by viewModel.pendingNextEpisode.collectAsStateWithLifecycle()
    val canPlayPreviousEpisode by viewModel.canPlayPreviousEpisode.collectAsStateWithLifecycle()
    val canPlayNextEpisode by viewModel.canPlayNextEpisode.collectAsStateWithLifecycle()
    val controlsVisible by viewModel.controlsVisible.collectAsStateWithLifecycle()
    val availableSubtitles by viewModel.availableSubtitles.collectAsStateWithLifecycle()
    val availableAudioTracks by viewModel.availableAudioTracks.collectAsStateWithLifecycle()
    val selectedSubtitleTrackIndex by viewModel.selectedSubtitleTrackIndex.collectAsStateWithLifecycle()
    val selectedAudioTrackIndex by viewModel.selectedAudioTrackIndex.collectAsStateWithLifecycle()
    val playbackSpeed by viewModel.playbackSpeed.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val displayTitle by viewModel.displayTitle.collectAsStateWithLifecycle()
    val displaySubtitle by viewModel.displaySubtitle.collectAsStateWithLifecycle()
    val currentVideoSignalDescriptor by viewModel.currentVideoSignalDescriptor.collectAsStateWithLifecycle()
    val currentRenderRuleKey by viewModel.currentRenderRuleKey.collectAsStateWithLifecycle()
    val currentRequestedBackend by viewModel.currentRequestedBackend.collectAsStateWithLifecycle()
    val currentActiveBackend by viewModel.currentActiveBackend.collectAsStateWithLifecycle()
    val fallbackReason by viewModel.fallbackReason.collectAsStateWithLifecycle()
    val formatAwarePreferences by viewModel.formatAwarePreferences.collectAsStateWithLifecycle()
    val subtitleBackgroundTransparent by viewModel.subtitleBackgroundTransparent.collectAsStateWithLifecycle()
    val episodeComments by viewModel.episodeComments.collectAsStateWithLifecycle()
    val subtitleTranslationState by viewModel.subtitleTranslationState.collectAsStateWithLifecycle()
    val keepScreenOn = playbackState.keepsScreenOn()
    val view = LocalView.current
    val playerFocusRequester = remember { FocusRequester() }
    val timelineFocusRequester = remember { FocusRequester() }
    val transportFocusRequester = remember { FocusRequester() }
    val pictureFocusRequester = remember { FocusRequester() }
    val speedFocusRequester = remember { FocusRequester() }
    val subtitlesFocusRequester = remember { FocusRequester() }
    val audioFocusRequester = remember { FocusRequester() }
    val commentsFocusRequester = remember { FocusRequester() }
    val currentPlaybackSource = activePlaybackSource ?: playbackSource
    val pendingDebugCaptureLabel = viewModel.pendingGlFrameCaptureLabel()
    var preferCapturableTextureView by remember(playbackSource) {
        mutableStateOf(!pendingDebugCaptureLabel.isNullOrBlank())
    }
    LaunchedEffect(pendingDebugCaptureLabel) {
        preferCapturableTextureView = latchCapturableTextureViewForPlaybackSession(
            wasAlreadyLatched = preferCapturableTextureView,
            pendingLabel = pendingDebugCaptureLabel,
        )
    }
    val screenOwnerToken = remember(playbackSource) { Any() }
    var hasStartedPlayback by remember(playbackSource) { mutableStateOf(false) }
    val playerViewHost = remember(preferCapturableTextureView) {
        resolvePlayerViewHost(preferCapturableTextureView)
    }
    val context = LocalContext.current
    var openMenu by remember { mutableStateOf<PlayerMenu?>(null) }
    var infoPanelVisible by remember { mutableStateOf(false) }
    var commentsPanelVisible by remember { mutableStateOf(false) }
    var subtitleTranslateDialogVisible by remember { mutableStateOf(false) }
    var infoTab by remember { mutableStateOf(PlayerInfoTab.Information) }
    var pressedDedicatedIntent by remember { mutableStateOf<MiruPlayInputIntent?>(null) }
    var pendingChromeFocus by remember { mutableStateOf<PlayerChromeFocusTarget?>(null) }
    var exitConfirmationStartedAt by remember(playbackSource) { mutableStateOf(0L) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var lastStandardDebugCaptureAttempt by remember(playbackSource) {
        mutableStateOf<StandardDebugCaptureAttempt?>(null)
    }
    val navigateBack = remember(onNavigateBack, screenOwnerToken) {
        {
            viewModel.saveCurrentProgressAndNavigate(screenOwnerToken, onNavigateBack)
        }
    }
    val requestExit = {
        val now = SystemClock.elapsedRealtime()
        if (isConfirmedPlayerExit(exitConfirmationStartedAt, now)) {
            exitConfirmationStartedAt = 0L
            navigateBack()
        } else {
            exitConfirmationStartedAt = now
            Toast.makeText(context, context.getString(R.string.player_press_again_to_exit), Toast.LENGTH_SHORT).show()
        }
    }

    val focusTargetForMenu: (PlayerMenu) -> PlayerChromeFocusTarget = { menu ->
        when (menu) {
            PlayerMenu.Picture -> PlayerChromeFocusTarget.Picture
            PlayerMenu.Speed -> PlayerChromeFocusTarget.Speed
            PlayerMenu.Subtitles -> PlayerChromeFocusTarget.Subtitles
            PlayerMenu.Audio -> PlayerChromeFocusTarget.Audio
        }
    }
    val closeOpenOverlay = {
        if (infoPanelVisible) {
            infoPanelVisible = false
        } else if (commentsPanelVisible) {
            commentsPanelVisible = false
            viewModel.showControls()
        } else {
            openMenu?.let { pendingChromeFocus = focusTargetForMenu(it) }
            openMenu = null
            viewModel.showControls()
        }
    }
    val toggleInfoPanel = {
        if (infoPanelVisible) {
            infoPanelVisible = false
        } else {
            openMenu = null
            commentsPanelVisible = false
            viewModel.hideControls()
            infoPanelVisible = true
        }
    }
    val openCommentsPanel = {
        infoPanelVisible = false
        openMenu = null
        viewModel.hideControls()
        commentsPanelVisible = true
        if (episodeComments.episodeId == null && episodeComments.errorMessage == null && !episodeComments.isLoading) {
            viewModel.loadEpisodeComments()
        }
    }

    LaunchedEffect(playbackSource) {
        commentsPanelVisible = false
    }

    LaunchedEffect(playbackSource, hasStartedPlayback, screenOwnerToken) {
        if (!hasStartedPlayback) {
            hasStartedPlayback = true
            viewModel.play(playbackSource, screenOwnerToken)
        }
    }

    LaunchedEffect(Unit) {
        playerFocusRequester.requestFocus()
    }

    LaunchedEffect(Unit) {
        viewModel.finishEvents.collect { event ->
            when (event) {
                PlaybackFinishEvent.NavigateBack -> onNavigateBack()
            }
        }
    }

    LaunchedEffect(controlsVisible, infoPanelVisible, commentsPanelVisible) {
        if (!controlsVisible && !infoPanelVisible && !commentsPanelVisible) {
            openMenu = null
            playerFocusRequester.requestFocus()
        }
    }

    LaunchedEffect(controlsVisible, openMenu, pendingChromeFocus) {
        if (controlsVisible && openMenu == null) {
            when (pendingChromeFocus) {
                PlayerChromeFocusTarget.Picture -> pictureFocusRequester.requestFocus()
                PlayerChromeFocusTarget.Speed -> speedFocusRequester.requestFocus()
                PlayerChromeFocusTarget.Subtitles -> subtitlesFocusRequester.requestFocus()
                PlayerChromeFocusTarget.Audio -> audioFocusRequester.requestFocus()
                null,
                PlayerChromeFocusTarget.Timeline,
                -> timelineFocusRequester.requestFocus()
            }
            pendingChromeFocus = null
        }
    }

    PlayerControlsAutoHide(
        viewModel = viewModel,
        playbackState = playbackState,
        openMenu = openMenu,
        onInteraction = { exitConfirmationStartedAt = 0L },
    )

    StandardDebugFrameCapture(
        viewModel = viewModel,
        playbackState = playbackState,
        playerViewRef = playerViewRef,
        lastAttempt = lastStandardDebugCaptureAttempt,
        onAttempt = { lastStandardDebugCaptureAttempt = it },
    )

    DisposableEffect(view, keepScreenOn) {
        val window = view.context.findActivity()?.window
        if (keepScreenOn) {
            view.keepScreenOn = true
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            view.keepScreenOn = false
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            view.keepScreenOn = false
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    DisposableEffect(screenOwnerToken) {
        onDispose {
            viewModel.unbindVlcVideoHost(screenOwnerToken)
            viewModel.stopPlaybackWhenLeaving(screenOwnerToken)
        }
    }

    LaunchedEffect(
        playerViewHost,
        currentActiveBackend,
        currentRequestedBackend,
    ) {
        Log.i(
            "PlayerScreen",
            "Resolved video host host=$playerViewHost active=$currentActiveBackend requested=$currentRequestedBackend",
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(playerFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                val intent = event.key.toMiruPlayInputIntent()
                val repeatsDedicatedCommand =
                    event.type == KeyEventType.KeyDown &&
                        intent?.isDedicatedPlayerRemoteIntent() == true &&
                        pressedDedicatedIntent == intent
                val consumed = handlePlayerKey(
                    event = event,
                    repeatsDedicatedCommand = repeatsDedicatedCommand,
                    controlsVisible = controlsVisible,
                    hasOpenMenu = openMenu != null || infoPanelVisible || commentsPanelVisible,
                    hasSubtitles = availableSubtitles.isNotEmpty(),
                    canPlayPreviousEpisode = canPlayPreviousEpisode,
                    canPlayNextEpisode = canPlayNextEpisode,
                    viewModel = viewModel,
                    onCloseMenu = closeOpenOverlay,
                    onHideControls = {
                        openMenu = null
                        viewModel.hideControls()
                    },
                    onOpenCaptions = {
                        infoPanelVisible = false
                        commentsPanelVisible = false
                        if (openMenu == PlayerMenu.Subtitles) {
                            pendingChromeFocus = PlayerChromeFocusTarget.Subtitles
                            openMenu = null
                        } else {
                            viewModel.showControls()
                            openMenu = PlayerMenu.Subtitles
                        }
                    },
                    onFocusOptions = {
                        infoPanelVisible = false
                        commentsPanelVisible = false
                        openMenu = null
                        pendingChromeFocus = PlayerChromeFocusTarget.Picture
                        viewModel.showControls()
                    },
                    onToggleInfo = toggleInfoPanel,
                    onStop = navigateBack,
                    onNavigateBack = requestExit,
                )
                if (intent?.isDedicatedPlayerRemoteIntent() == true) {
                    when (event.type) {
                        KeyEventType.KeyDown -> pressedDedicatedIntent = intent
                        KeyEventType.KeyUp -> if (pressedDedicatedIntent == intent) {
                            pressedDedicatedIntent = null
                        }
                        else -> Unit
                    }
                }
                consumed
            }
            .pointerInput(Unit) {
                detectTapGestures {
                    viewModel.showControls()
                }
            }
    ) {
        val player = viewModel.getPlayer()
        val displayPlayer = remember(player) { player?.let(::SubtitleTransformingPlayer) }
        val usesNativeVideoHost = viewModel.usesVlcVideoLayout()
        if (usesNativeVideoHost) {
            AndroidView(
                factory = { context ->
                    FrameLayout(context).apply {
                        isClickable = true
                        isFocusable = false
                        isFocusableInTouchMode = false
                        setOnClickListener { viewModel.showControls() }
                        doOnAttach {
                            if (isAttachedToWindow && width > 0 && height > 0) {
                                viewModel.bindVlcVideoHost(this)
                            } else {
                                doOnLayout { viewModel.bindVlcVideoHost(this) }
                            }
                        }
                    }
                },
                update = { host ->
                    if (viewModel.needsVlcVideoHostBinding()) {
                        viewModel.bindVlcVideoHost(host)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else if (displayPlayer != null) {
            key(playerViewHost) {
                AndroidView(
                     factory = { context ->
                         (LayoutInflater.from(context).inflate(
                             playerViewHost.layoutResId,
                             /* root = */ null as android.view.ViewGroup?,
                             false
                         ) as PlayerView).apply {
                             playerViewRef = this
                             installLibassSubtitleOverlay(this)
                                 .bind(viewModel.getLibassSubtitleSession())
                             this.player = displayPlayer
                             useController = false
                             resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                             setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                             applySubtitlePreferences(
                                 controlsVisible = controlsVisible,
                                 transparentBackground = subtitleBackgroundTransparent,
                             )
                             isClickable = true
                             isFocusable = false
                             isFocusableInTouchMode = false
                             setOnClickListener { viewModel.showControls() }
                         }
                     },
                     update = { view ->
                         playerViewRef = view
                         installLibassSubtitleOverlay(view)
                             .bind(viewModel.getLibassSubtitleSession())
                         view.player = displayPlayer
                         view.applySubtitlePreferences(
                             controlsVisible = controlsVisible,
                             transparentBackground = subtitleBackgroundTransparent,
                         )
                         view.setOnClickListener { viewModel.showControls() }
                     },
                     onRelease = { view ->
                         playerViewRef = releasePlayerView(view, playerViewRef)
                     },
                     modifier = Modifier.fillMaxSize()
                 )
            }
        } else {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(96.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            PlayerChrome(
                title = displayTitle.resolve().ifBlank { currentPlaybackSource.mediaSourceId },
                sourceLabel = displaySubtitle.ifBlank { currentPlaybackSource.mediaSourceId },
                playbackState = playbackState,
                viewModel = viewModel,
                subtitles = availableSubtitles,
                audioTracks = availableAudioTracks,
                selectedSubtitleTrackIndex = selectedSubtitleTrackIndex,
                selectedAudioTrackIndex = selectedAudioTrackIndex,
                playbackSpeed = playbackSpeed,
                signalFormatLabel = currentVideoSignalDescriptor?.displayLabel(),
                currentPicturePreset = viewModel.currentToneMappingPreset(),
                timelineFocusRequester = timelineFocusRequester,
                transportFocusRequester = transportFocusRequester,
                pictureFocusRequester = pictureFocusRequester,
                speedFocusRequester = speedFocusRequester,
                subtitlesFocusRequester = subtitlesFocusRequester,
                audioFocusRequester = audioFocusRequester,
                commentsFocusRequester = commentsFocusRequester,
                canPlayPreviousEpisode = canPlayPreviousEpisode,
                canPlayNextEpisode = canPlayNextEpisode,
                onBack = navigateBack,
                onInfo = toggleInfoPanel,
                onComments = openCommentsPanel,
                onTogglePlayback = {
                    viewModel.togglePlayback()
                    viewModel.showControls()
                },
                onPreviousEpisode = viewModel::playPreviousEpisode,
                onNextEpisode = viewModel::playNextEpisode,
                onSkipBackward = {
                    viewModel.skipBackward()
                    viewModel.showControls()
                },
                onSkipForward = {
                    viewModel.skipForward()
                    viewModel.showControls()
                },
                onSelectSubtitle = { index ->
                    viewModel.selectSubtitle(index)
                    viewModel.showControls()
                },
                onSelectAudioTrack = { index ->
                    viewModel.selectAudioTrack(index)
                    viewModel.showControls()
                },
                onSelectSpeed = { speed ->
                    viewModel.setPlaybackSpeed(speed)
                    viewModel.showControls()
                },
                onSelectPicturePreset = { preset ->
                    viewModel.applyToneMappingPresetForCurrentFormat(preset)
                    viewModel.showControls()
                },
                onSavePictureDefault = {
                    viewModel.saveCurrentToneMappingRuleAsDefault()
                    viewModel.showControls()
                },
                onResetPictureSession = {
                    viewModel.resetCurrentToneMappingToDefault()
                    viewModel.showControls()
                },
                onTranslateSubtitles = {
                    subtitleTranslateDialogVisible = true
                },
                openMenu = openMenu,
                onOpenMenuChange = { menu ->
                    if (openMenu == menu) {
                        pendingChromeFocus = focusTargetForMenu(menu)
                        openMenu = null
                    } else {
                        openMenu = menu
                    }
                },
            )
        }

        AnimatedVisibility(
            visible = commentsPanelVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            BangumiCommentsPanel(
                state = episodeComments,
                onRetry = { viewModel.loadEpisodeComments() },
                onLoadMore = { viewModel.loadEpisodeComments(loadMore = true) },
            )
        }

        AnimatedVisibility(
            visible = infoPanelVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            LivePlayerInfoPanel(
                viewModel = viewModel,
                tab = infoTab,
                onTabChange = { infoTab = it },
                title = displayTitle.resolve().ifBlank { currentPlaybackSource.mediaSourceId },
                sourceLabel = displaySubtitle.ifBlank { currentPlaybackSource.mediaSourceId },
                source = currentPlaybackSource,
                playbackState = playbackState,
                playbackSpeed = playbackSpeed,
                signal = currentVideoSignalDescriptor,
                requestedBackend = currentRequestedBackend,
                activeBackend = currentActiveBackend,
                fallbackReason = fallbackReason,
                subtitles = availableSubtitles,
                audioTracks = availableAudioTracks,
                selectedSubtitleTrackIndex = selectedSubtitleTrackIndex,
                selectedAudioTrackIndex = selectedAudioTrackIndex,
            )
        }

        if (subtitleTranslateDialogVisible) {
            SubtitleTranslateDialog(
                sourceTrackLabel = selectedSubtitleTrackIndex
                    ?.let { index -> availableSubtitles.getOrNull(index)?.let { playbackSubtitleOptionLabel(it, index)?.resolve() } },
                deepSeekKeyConfigured = viewModel.isDeepSeekKeyConfigured(),
                defaultTargetLanguageCode = viewModel.defaultTranslationTargetLanguage(),
                state = subtitleTranslationState,
                onTranslate = viewModel::translateSelectedSubtitle,
                onDismiss = { subtitleTranslateDialogVisible = false },
                onTranslated = {
                    subtitleTranslateDialogVisible = false
                    openMenu = null
                    viewModel.showControls()
                },
            )
        }

        pendingNextEpisode?.let { episode ->
            EpisodeVersionDialog(
                episode = episode,
                onDismiss = viewModel::cancelNextVersionSelection,
                onPlay = viewModel::playNextVersion,
            )
        }

        if (errorMessage != null) {
            ErrorOverlay(
                message = errorMessage!!,
                onRetry = viewModel::retry,
                onExit = navigateBack,
            )
        }

        PlaybackHealthHud(
            viewModel = viewModel,
            modifier = Modifier.align(Alignment.TopStart),
        )
    }
}

private fun PlaybackState.keepsScreenOn(): Boolean =
    this is PlaybackState.Loading ||
        this is PlaybackState.Playing ||
        this is PlaybackState.Buffering

internal data class StandardDebugCaptureAttempt(
    val label: String,
    val positionMs: Long,
)

internal fun shouldScheduleStandardDebugCapture(
    pendingLabel: String?,
    playbackState: PlaybackState,
    currentPosition: Long,
): Boolean {
    if (pendingLabel.isNullOrBlank()) {
        return false
    }
    if (playbackState !is PlaybackState.Playing && playbackState !is PlaybackState.Paused) {
        return false
    }
    return currentPosition >= STANDARD_DEBUG_CAPTURE_MIN_POSITION_MS
}

internal enum class PlayerViewHost(@LayoutRes val layoutResId: Int) {
    SurfaceView(R.layout.player_view_surface),
    SurfaceTextureView(R.layout.player_view_texture),
}

internal fun resolvePlayerViewHost(preferCapturableTextureView: Boolean): PlayerViewHost =
    if (preferCapturableTextureView) PlayerViewHost.SurfaceTextureView else PlayerViewHost.SurfaceView

internal fun latchCapturableTextureViewForPlaybackSession(
    wasAlreadyLatched: Boolean,
    pendingLabel: String?,
): Boolean = wasAlreadyLatched || !pendingLabel.isNullOrBlank()

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun PlayerChrome(
    title: String,
    sourceLabel: String,
    playbackState: PlaybackState,
    viewModel: PlayerViewModel,
    subtitles: List<SubtitleTrack>,
    audioTracks: List<AudioTrack>,
    selectedSubtitleTrackIndex: Int?,
    selectedAudioTrackIndex: Int?,
    playbackSpeed: Float,
    signalFormatLabel: UiText?,
    currentPicturePreset: ToneMappingProfilePreset,
    timelineFocusRequester: FocusRequester,
    transportFocusRequester: FocusRequester,
    pictureFocusRequester: FocusRequester,
    speedFocusRequester: FocusRequester,
    subtitlesFocusRequester: FocusRequester,
    audioFocusRequester: FocusRequester,
    commentsFocusRequester: FocusRequester,
    canPlayPreviousEpisode: Boolean,
    canPlayNextEpisode: Boolean,
    onBack: () -> Unit,
    onInfo: () -> Unit,
    onComments: () -> Unit,
    onTogglePlayback: () -> Unit,
    onPreviousEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onSkipBackward: () -> Unit,
    onSkipForward: () -> Unit,
    onSelectSubtitle: (Int?) -> Unit,
    onSelectAudioTrack: (Int) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectPicturePreset: (ToneMappingProfilePreset) -> Unit,
    onSavePictureDefault: () -> Unit,
    onResetPictureSession: () -> Unit,
    onTranslateSubtitles: () -> Unit = {},
    openMenu: PlayerMenu?,
    onOpenMenuChange: (PlayerMenu) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.54f),
                        Color.Black.copy(alpha = 0.02f),
                        Color.Black.copy(alpha = 0.64f)
                    )
                )
            )
    ) {
        PlayerTopBar(
            title = title,
            sourceLabel = sourceLabel,
            onBack = onBack,
            onInfo = onInfo,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        TransportControls(
            isPlaying = playbackState is PlaybackState.Playing,
            isLoading = playbackState is PlaybackState.Loading || playbackState is PlaybackState.Buffering,
            canPlayPreviousEpisode = canPlayPreviousEpisode,
            canPlayNextEpisode = canPlayNextEpisode,
            focusRequester = transportFocusRequester,
            onPreviousEpisode = onPreviousEpisode,
            onNextEpisode = onNextEpisode,
            onTogglePlayback = onTogglePlayback,
            onSkipBackward = onSkipBackward,
            onSkipForward = onSkipForward,
            modifier = Modifier.align(Alignment.Center)
        )

        if (openMenu != null) {
            PlayerOptionsPanel(
                menu = openMenu!!,
                subtitles = subtitles,
                audioTracks = audioTracks,
                selectedSubtitleTrackIndex = selectedSubtitleTrackIndex,
                selectedAudioTrackIndex = selectedAudioTrackIndex,
                playbackSpeed = playbackSpeed,
                currentPicturePreset = currentPicturePreset,
                onSelectSubtitle = onSelectSubtitle,
                onSelectAudioTrack = onSelectAudioTrack,
                onSelectSpeed = onSelectSpeed,
                onSelectPicturePreset = onSelectPicturePreset,
                onSavePictureDefault = onSavePictureDefault,
                onResetPictureSession = onResetPictureSession,
                onTranslateSubtitles = onTranslateSubtitles,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 52.dp, end = 52.dp, bottom = 164.dp)
            )
        }

        LivePlayerBottomBar(
            viewModel = viewModel,
            subtitles = subtitles,
            audioTracks = audioTracks,
            selectedSubtitleTrackIndex = selectedSubtitleTrackIndex,
            selectedAudioTrackIndex = selectedAudioTrackIndex,
            playbackSpeed = playbackSpeed,
            signalFormatLabel = signalFormatLabel,
            openMenu = openMenu,
            timelineFocusRequester = timelineFocusRequester,
            transportFocusRequester = transportFocusRequester,
            pictureFocusRequester = pictureFocusRequester,
            speedFocusRequester = speedFocusRequester,
            subtitlesFocusRequester = subtitlesFocusRequester,
            audioFocusRequester = audioFocusRequester,
            commentsFocusRequester = commentsFocusRequester,
            onSkipBackward = onSkipBackward,
            onSkipForward = onSkipForward,
            onComments = onComments,
            onOpenMenu = { menu ->
                onOpenMenuChange(menu)
            },
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

@Composable
private fun PlayerTopBar(
    title: String,
    sourceLabel: String,
    onBack: () -> Unit,
    onInfo: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 44.dp, vertical = 34.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlayerIconButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            label = playbackBackLabel().resolve(),
            onClick = onBack,
            size = 54.dp
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = TvTypography.subtitle,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sourceLabel,
                style = TvTypography.body,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        PlayerIconButton(
            icon = Icons.Filled.Info,
            label = stringResource(R.string.player_info_title),
            onClick = onInfo,
            size = 54.dp,
        )
    }
}

@Composable
private fun TransportControls(
    isPlaying: Boolean,
    isLoading: Boolean,
    canPlayPreviousEpisode: Boolean,
    canPlayNextEpisode: Boolean,
    focusRequester: FocusRequester,
    onPreviousEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onTogglePlayback: () -> Unit,
    onSkipBackward: () -> Unit,
    onSkipForward: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.24f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlayerIconButton(
            icon = Icons.Filled.SkipPrevious,
            label = stringResource(R.string.player_prev_episode),
            onClick = onPreviousEpisode,
            size = 54.dp,
            enabled = canPlayPreviousEpisode,
        )
        PlayerIconButton(
            icon = Icons.Filled.FastRewind,
            label = playbackSeekBackLabel(PLAYBACK_SEEK_BACK_SECONDS).resolve(),
            onClick = onSkipBackward,
            size = 62.dp
        )
        PlayerIconButton(
            icon = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            label = (if (isPlaying) playbackPauseLabel() else playbackPlayLabel()).resolve(),
            onClick = onTogglePlayback,
            size = 82.dp,
            modifier = Modifier.focusRequester(focusRequester),
            prominent = true,
            enabled = !isLoading
        )
        PlayerIconButton(
            icon = Icons.Filled.FastForward,
            label = playbackSeekForwardLabel(PLAYBACK_SEEK_FORWARD_SECONDS).resolve(),
            onClick = onSkipForward,
            size = 62.dp
        )
        PlayerIconButton(
            icon = Icons.Filled.SkipNext,
            label = stringResource(R.string.player_next_episode),
            onClick = onNextEpisode,
            size = 54.dp,
            enabled = canPlayNextEpisode,
        )
    }
}

@Composable
private fun LivePlayerBottomBar(
    viewModel: PlayerViewModel,
    subtitles: List<SubtitleTrack>,
    audioTracks: List<AudioTrack>,
    selectedSubtitleTrackIndex: Int?,
    selectedAudioTrackIndex: Int?,
    playbackSpeed: Float,
    signalFormatLabel: UiText?,
    openMenu: PlayerMenu?,
    timelineFocusRequester: FocusRequester,
    transportFocusRequester: FocusRequester,
    pictureFocusRequester: FocusRequester,
    speedFocusRequester: FocusRequester,
    subtitlesFocusRequester: FocusRequester,
    audioFocusRequester: FocusRequester,
    commentsFocusRequester: FocusRequester,
    onSkipBackward: () -> Unit,
    onSkipForward: () -> Unit,
    onComments: () -> Unit,
    onOpenMenu: (PlayerMenu) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentPosition by viewModel.currentPosition.collectAsStateWithLifecycle()
    val duration by viewModel.duration.collectAsStateWithLifecycle()
    PlayerBottomBar(
        currentPosition = currentPosition,
        duration = duration,
        subtitles = subtitles,
        audioTracks = audioTracks,
        selectedSubtitleTrackIndex = selectedSubtitleTrackIndex,
        selectedAudioTrackIndex = selectedAudioTrackIndex,
        playbackSpeed = playbackSpeed,
        signalFormatLabel = signalFormatLabel,
        openMenu = openMenu,
        timelineFocusRequester = timelineFocusRequester,
        transportFocusRequester = transportFocusRequester,
        pictureFocusRequester = pictureFocusRequester,
        speedFocusRequester = speedFocusRequester,
        subtitlesFocusRequester = subtitlesFocusRequester,
        audioFocusRequester = audioFocusRequester,
        commentsFocusRequester = commentsFocusRequester,
        onSkipBackward = onSkipBackward,
        onSkipForward = onSkipForward,
        onComments = onComments,
        onOpenMenu = onOpenMenu,
        modifier = modifier,
    )
}

@Composable
private fun LivePlayerInfoPanel(
    viewModel: PlayerViewModel,
    tab: PlayerInfoTab,
    onTabChange: (PlayerInfoTab) -> Unit,
    title: String,
    sourceLabel: String,
    source: PlaybackSource,
    playbackState: PlaybackState,
    playbackSpeed: Float,
    signal: VideoSignalDescriptor?,
    requestedBackend: PlaybackRenderBackend,
    activeBackend: PlaybackRenderBackend,
    fallbackReason: String?,
    subtitles: List<SubtitleTrack>,
    audioTracks: List<AudioTrack>,
    selectedSubtitleTrackIndex: Int?,
    selectedAudioTrackIndex: Int?,
) {
    val currentPosition by viewModel.currentPosition.collectAsStateWithLifecycle()
    val duration by viewModel.duration.collectAsStateWithLifecycle()
    PlayerInfoPanel(
        tab = tab,
        onTabChange = onTabChange,
        title = title,
        sourceLabel = sourceLabel,
        source = source,
        playbackState = playbackState,
        currentPosition = currentPosition,
        duration = duration,
        playbackSpeed = playbackSpeed,
        signal = signal,
        requestedBackend = requestedBackend,
        activeBackend = activeBackend,
        fallbackReason = fallbackReason,
        subtitles = subtitles,
        audioTracks = audioTracks,
        selectedSubtitleTrackIndex = selectedSubtitleTrackIndex,
        selectedAudioTrackIndex = selectedAudioTrackIndex,
    )
}

@Composable
private fun PlayerControlsAutoHide(
    viewModel: PlayerViewModel,
    playbackState: PlaybackState,
    openMenu: PlayerMenu?,
    onInteraction: () -> Unit,
) {
    val controlsVisible by viewModel.controlsVisible.collectAsStateWithLifecycle()
    val controlsInteractionToken by viewModel.controlsInteractionToken.collectAsStateWithLifecycle()
    LaunchedEffect(controlsVisible, controlsInteractionToken, playbackState, openMenu) {
        if (controlsVisible || openMenu != null) {
            onInteraction()
        }
        if (controlsVisible && openMenu == null && playbackState is PlaybackState.Playing) {
            delay(4200)
            viewModel.hideControls()
        }
    }
}

@Composable
private fun StandardDebugFrameCapture(
    viewModel: PlayerViewModel,
    playbackState: PlaybackState,
    playerViewRef: PlayerView?,
    lastAttempt: StandardDebugCaptureAttempt?,
    onAttempt: (StandardDebugCaptureAttempt) -> Unit,
) {
    val currentPosition by viewModel.currentPosition.collectAsStateWithLifecycle()
    val shouldCapture = shouldScheduleStandardDebugCapture(
        pendingLabel = viewModel.pendingGlFrameCaptureLabel(),
        playbackState = playbackState,
        currentPosition = currentPosition,
    )
    LaunchedEffect(playbackState, currentPosition, playerViewRef, shouldCapture) {
        val pendingLabel = viewModel.pendingGlFrameCaptureLabel() ?: return@LaunchedEffect
        if (!shouldCapture) return@LaunchedEffect
        val host = playerViewRef ?: return@LaunchedEffect
        if (
            lastAttempt?.label == pendingLabel &&
            currentPosition - lastAttempt.positionMs < STANDARD_DEBUG_CAPTURE_RETRY_INTERVAL_MS
        ) {
            return@LaunchedEffect
        }
        onAttempt(StandardDebugCaptureAttempt(label = pendingLabel, positionMs = currentPosition))
        Log.i(
            "PlayerScreen",
            "Scheduling PlayerView debug capture label=$pendingLabel positionMs=$currentPosition host=${host.javaClass.simpleName}",
        )
        delay(250)
        if (viewModel.pendingGlFrameCaptureLabel() == pendingLabel) {
            host.post {
                host.captureCurrentFrame(pendingLabel) { capturedLabel ->
                    viewModel.clearPendingGlFrameCaptureLabel(capturedLabel)
                }
            }
        }
    }
}

private fun Modifier.playerFocusScale(focused: Boolean, focusedScale: Float): Modifier =
    graphicsLayer {
        val scale = if (focused) focusedScale else 1f
        scaleX = scale
        scaleY = scale
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerBottomBar(
    currentPosition: Long,
    duration: Long,
    subtitles: List<SubtitleTrack>,
    audioTracks: List<AudioTrack>,
    selectedSubtitleTrackIndex: Int?,
    selectedAudioTrackIndex: Int?,
    playbackSpeed: Float,
    signalFormatLabel: UiText?,
    openMenu: PlayerMenu?,
    timelineFocusRequester: FocusRequester,
    transportFocusRequester: FocusRequester,
    pictureFocusRequester: FocusRequester,
    speedFocusRequester: FocusRequester,
    subtitlesFocusRequester: FocusRequester,
    audioFocusRequester: FocusRequester,
    commentsFocusRequester: FocusRequester,
    onSkipBackward: () -> Unit,
    onSkipForward: () -> Unit,
    onComments: () -> Unit,
    onOpenMenu: (PlayerMenu) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.44f))
            .padding(start = 52.dp, end = 52.dp, top = 22.dp, bottom = 36.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TimeText(formatPlaybackPosition(currentPosition))
            PlaybackTimeline(
                progress = PlaybackTimingConventions.playbackProgressFraction(currentPosition, duration),
                focusRequester = timelineFocusRequester,
                upFocusRequester = transportFocusRequester,
                downFocusRequester = when {
                    audioTracks.isNotEmpty() -> audioFocusRequester
                    subtitles.isNotEmpty() -> subtitlesFocusRequester
                    else -> commentsFocusRequester
                },
                onSkipBackward = onSkipBackward,
                onSkipForward = onSkipForward,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 18.dp)
            )
            TimeText(formatPlaybackPosition(duration))
        }

        Spacer(Modifier.height(18.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
            maxItemsInEachRow = 5,
        ) {
            PlayerInfoChip(
                icon = Icons.Filled.GraphicEq,
                text = signalFormatLabel?.resolve() ?: playbackLocalSourceLabel().resolve()
            )
            PlayerActionChip(
                icon = Icons.Filled.Forum,
                text = stringResource(R.string.player_comments),
                selected = false,
                onClick = onComments,
                modifier = Modifier
                    .focusRequester(commentsFocusRequester)
                    .focusProperties {
                        if (openMenu == null) up = timelineFocusRequester
                    },
            )
            PlayerActionChip(
                icon = Icons.Filled.PhotoFilter,
                text = pictureOsdMenuTitleLabel().resolve(),
                selected = openMenu == PlayerMenu.Picture,
                onClick = { onOpenMenu(PlayerMenu.Picture) },
                modifier = Modifier
                    .focusRequester(pictureFocusRequester)
                    .focusProperties {
                        if (openMenu == null) up = timelineFocusRequester
                    },
            )
            PlayerActionChip(
                icon = Icons.Filled.Speed,
                text = playbackSpeedChipLabel(playbackSpeed).resolve(),
                selected = openMenu == PlayerMenu.Speed,
                onClick = { onOpenMenu(PlayerMenu.Speed) },
                modifier = Modifier
                    .focusRequester(speedFocusRequester)
                    .focusProperties {
                        if (openMenu == null) up = timelineFocusRequester
                    },
            )
            PlayerActionChip(
                icon = Icons.Filled.Subtitles,
                text = (selectedSubtitleTrackIndex
                    ?.let { index -> subtitles.getOrNull(index)?.let { playbackSubtitleOptionLabel(it, index) } }
                    ?: playbackSubtitleCountLabel(subtitles.size)).resolve(),
                selected = openMenu == PlayerMenu.Subtitles,
                enabled = subtitles.isNotEmpty(),
                onClick = { onOpenMenu(PlayerMenu.Subtitles) },
                modifier = Modifier
                    .focusRequester(subtitlesFocusRequester)
                    .focusProperties {
                        if (openMenu == null) up = timelineFocusRequester
                    },
            )
            PlayerActionChip(
                icon = Icons.Filled.Audiotrack,
                text = (selectedAudioTrackIndex
                    ?.let { index ->
                        audioTracks.getOrNull(index)?.let {
                            playbackAudioOptionLabel(it.title, it.language, index)
                        }
                    }
                    ?: playbackAudioTrackCountLabel(audioTracks.size)).resolve(),
                selected = openMenu == PlayerMenu.Audio,
                enabled = audioTracks.isNotEmpty(),
                onClick = { onOpenMenu(PlayerMenu.Audio) },
                modifier = Modifier
                    .focusRequester(audioFocusRequester)
                    .focusProperties {
                        if (openMenu == null) up = timelineFocusRequester
                    },
            )
        }
    }
}

@Composable
internal fun PlaybackTimeline(
    progress: Float,
    focusRequester: FocusRequester,
    upFocusRequester: FocusRequester,
    downFocusRequester: FocusRequester,
    onSkipBackward: () -> Unit,
    onSkipForward: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(8.dp)

    Box(
        modifier = modifier
            .height(18.dp)
            .focusRequester(focusRequester)
            .focusProperties {
                up = upFocusRequester
                down = downFocusRequester
            }
            .testTag(PLAYER_TIMELINE_TEST_TAG)
            .clip(shape)
            .background(Color.White.copy(alpha = if (isFocused) 0.30f else 0.20f))
            .border(
                width = if (isFocused) 3.dp else 1.dp,
                color = if (isFocused) Color.White else Color.White.copy(alpha = 0.14f),
                shape = shape,
            )
            .onPreviewKeyEvent { event ->
                handlePlaybackTimelineKey(
                    key = event.key,
                    type = event.type,
                    onSkipBackward = onSkipBackward,
                    onSkipForward = onSkipForward,
                )
            }
            .focusable(interactionSource = interactionSource)
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .clip(shape)
                .background(AnimeRed)
        )
    }
}

@Composable
private fun TimeText(text: String) {
    Text(
        text = text,
        color = TextPrimary,
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun PlayerIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
    prominent: Boolean = false,
    enabled: Boolean = true
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val background = when {
        !enabled -> DarkSurface.copy(alpha = 0.45f)
        prominent -> AnimeRed
        isFocused -> AnimeRed.copy(alpha = 0.90f)
        else -> Color.White.copy(alpha = 0.16f)
    }

    Box(
        modifier = modifier
            .playerFocusScale(isFocused, 1.08f)
            .size(size)
            .clip(CircleShape)
            .background(background)
            .border(
                width = if (isFocused) 3.dp else 1.dp,
                color = if (isFocused) Color.White else Color.White.copy(alpha = 0.20f),
                shape = CircleShape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .onKeyEvent { event ->
                tvActivateKeyEvent(
                    key = event.key,
                    type = event.type,
                    enabled = enabled,
                    onActivate = onClick,
                )
            }
            .focusable(enabled = enabled, interactionSource = interactionSource),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) Color.White else TextSecondary.copy(alpha = 0.60f),
            modifier = Modifier.size(if (prominent) 40.dp else 30.dp)
        )
    }
}

@Composable
private fun PlayerInfoChip(
    icon: ImageVector,
    text: String
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TextPrimary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = text,
            color = TextPrimary,
            style = TvTypography.caption.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1
        )
    }
}

@Composable
private fun PlayerActionChip(
    icon: ImageVector,
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val background = when {
        !enabled -> Color.White.copy(alpha = 0.08f)
        selected -> AnimeRed.copy(alpha = 0.34f)
        isFocused -> AnimeRed.copy(alpha = 0.80f)
        else -> Color.White.copy(alpha = 0.12f)
    }
    val color = if (enabled) TextPrimary else TextSecondary.copy(alpha = 0.55f)

    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .playerFocusScale(isFocused, 1.04f)
            .height(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .onPreviewKeyEvent { event ->
                tvActivateKeyEvent(
                    key = event.key,
                    type = event.type,
                    enabled = enabled,
                    onActivate = onClick,
                )
            }
            .border(
                width = when {
                    isFocused -> 3.dp
                    selected -> 2.dp
                    else -> 1.dp
                },
                color = if (isFocused) Color.White else Color.White.copy(alpha = 0.14f),
                shape = RoundedCornerShape(8.dp)
            ),
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = background,
            contentColor = color,
            disabledContainerColor = background,
            disabledContentColor = color
        ),
        contentPadding = PaddingValues(horizontal = 14.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = text,
                color = color,
                style = TvTypography.body.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerOptionsPanel(
    menu: PlayerMenu,
    subtitles: List<SubtitleTrack>,
    audioTracks: List<AudioTrack>,
    selectedSubtitleTrackIndex: Int?,
    selectedAudioTrackIndex: Int?,
    playbackSpeed: Float,
    currentPicturePreset: ToneMappingProfilePreset,
    onSelectSubtitle: (Int?) -> Unit,
    onSelectAudioTrack: (Int) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectPicturePreset: (ToneMappingProfilePreset) -> Unit,
    onSavePictureDefault: () -> Unit,
    onResetPictureSession: () -> Unit,
    onTranslateSubtitles: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val initialFocusHandle = rememberInitialFocusHandle(key = menu)
    val speeds = remember { playbackSpeedOptions() }
    val picturePresets = remember { toneMappingPresetOptions() }
    val initialSpeedIndex = speeds.indexOf(playbackSpeed).takeIf { it >= 0 } ?: 0
    val initialPictureIndex = picturePresets.indexOf(currentPicturePreset).takeIf { it >= 0 } ?: 0
    val initialSubtitleItemIndex = selectedSubtitleTrackIndex?.plus(1) ?: 0
    val initialAudioIndex = selectedAudioTrackIndex?.takeIf { it in audioTracks.indices } ?: 0
    val subtitleListState = rememberLazyListState()
    val audioListState = rememberLazyListState()
    val scrollState = rememberScrollState()

    LaunchedEffect(menu, initialSubtitleItemIndex, initialAudioIndex) {
        when (menu) {
            PlayerMenu.Subtitles -> subtitleListState.scrollToItem(initialSubtitleItemIndex)
            PlayerMenu.Audio -> if (audioTracks.isNotEmpty()) {
                audioListState.scrollToItem(initialAudioIndex)
            }
            else -> Unit
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.58f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
            .padding(18.dp)
            .verticalScroll(scrollState)
    ) {
        Text(
            text = when (menu) {
                PlayerMenu.Speed -> playbackSpeedMenuTitle()
                PlayerMenu.Subtitles -> playbackSubtitlesMenuTitle()
                PlayerMenu.Audio -> playbackAudioMenuTitle()
                PlayerMenu.Picture -> pictureOsdMenuTitleLabel()
            }.resolve(),
            style = TvTypography.body.copy(fontWeight = FontWeight.SemiBold),
            color = TextPrimary
        )
        Spacer(Modifier.height(12.dp))
        when (menu) {
            PlayerMenu.Speed -> FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                speeds.forEachIndexed { index, speed ->
                    PlayerOptionButton(
                        text = playbackSpeedValueLabel(speed),
                        selected = speed == playbackSpeed,
                        onClick = { onSelectSpeed(speed) },
                        modifier = if (index == initialSpeedIndex) {
                            Modifier.then(initialFocusHandle.modifier())
                        } else {
                            Modifier
                        }
                    )
                }
            }
            PlayerMenu.Subtitles -> LazyRow(
                state = subtitleListState,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    PlayerOptionButton(
                        text = playbackSubtitleOffLabel().resolve(),
                        selected = selectedSubtitleTrackIndex == null,
                        onClick = { onSelectSubtitle(null) },
                        modifier = if (selectedSubtitleTrackIndex == null) {
                            Modifier.then(initialFocusHandle.modifier())
                        } else {
                            Modifier
                        },
                    )
                }
                itemsIndexed(subtitles) { index, track ->
                    PlayerOptionButton(
                        text = playbackSubtitleOptionLabel(track, index).resolve(),
                        selected = index == selectedSubtitleTrackIndex,
                        onClick = { onSelectSubtitle(index) },
                        modifier = if (index == selectedSubtitleTrackIndex) {
                            Modifier.then(initialFocusHandle.modifier())
                        } else {
                            Modifier
                        },
                    )
                }
                item {
                    PlayerOptionButton(
                        text = stringResource(R.string.player_translate_into),
                        selected = false,
                        onClick = onTranslateSubtitles,
                    )
                }
            }
            PlayerMenu.Audio -> LazyRow(
                state = audioListState,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(audioTracks) { index, track ->
                    PlayerOptionButton(
                        text = playbackAudioOptionLabel(
                            title = track.title,
                            language = track.language,
                            index = index,
                        ).resolve(),
                        selected = index == selectedAudioTrackIndex,
                        onClick = { onSelectAudioTrack(index) },
                        modifier = if (index == initialAudioIndex) {
                            Modifier.then(initialFocusHandle.modifier())
                        } else {
                            Modifier
                        },
                    )
                }
            }
            PlayerMenu.Picture -> Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    picturePresets.forEachIndexed { index, preset ->
                        PlayerOptionButton(
                            text = "${pictureSessionOverrideLabel().resolve()} ${toneMappingPresetLabel(preset).resolve()}",
                            selected = preset == currentPicturePreset,
                            onClick = { onSelectPicturePreset(preset) },
                            modifier = if (index == initialPictureIndex) {
                                Modifier.then(initialFocusHandle.modifier())
                            } else {
                                Modifier
                            }
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerOptionButton(
                        text = pictureSaveDefaultForFormatLabel().resolve(),
                        selected = false,
                        onClick = onSavePictureDefault,
                    )
                    PlayerOptionButton(
                        text = stringResource(R.string.player_reset_session),
                        selected = false,
                        onClick = onResetPictureSession,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerInfoPanel(
    tab: PlayerInfoTab,
    onTabChange: (PlayerInfoTab) -> Unit,
    title: String,
    sourceLabel: String,
    source: PlaybackSource,
    playbackState: PlaybackState,
    currentPosition: Long,
    duration: Long,
    playbackSpeed: Float,
    signal: VideoSignalDescriptor?,
    requestedBackend: PlaybackRenderBackend,
    activeBackend: PlaybackRenderBackend,
    fallbackReason: String?,
    subtitles: List<SubtitleTrack>,
    audioTracks: List<AudioTrack>,
    selectedSubtitleTrackIndex: Int?,
    selectedAudioTrackIndex: Int?,
) {
    val infoInitialFocus = rememberInitialFocusHandle()
    val scrollState = rememberScrollState()
    val selectedSubtitle = (selectedSubtitleTrackIndex
        ?.let { index -> subtitles.getOrNull(index)?.let { playbackSubtitleOptionLabel(it, index) } }
        ?: playbackSubtitleOffLabel()).resolve()
    val selectedAudio = (selectedAudioTrackIndex
        ?.let { index ->
            audioTracks.getOrNull(index)?.let {
                playbackAudioOptionLabel(it.title, it.language, index)
            }
        }
        ?: uiText("common_em_dash", "—")).resolve()

    Column(
        modifier = Modifier
            .width(480.dp)
            .fillMaxHeight()
            .background(Color.Black.copy(alpha = 0.66f))
            .border(1.dp, Color.White.copy(alpha = 0.14f))
            .padding(horizontal = 26.dp, vertical = 28.dp),
    ) {
        Text(
            text = stringResource(R.string.player_info_title),
            style = TvTypography.subtitle,
            color = TextPrimary,
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlayerOptionButton(
                text = stringResource(R.string.player_tab_info),
                selected = tab == PlayerInfoTab.Information,
                onClick = { onTabChange(PlayerInfoTab.Information) },
                modifier = infoInitialFocus.modifier(),
            )
            PlayerOptionButton(
                text = stringResource(R.string.player_tab_diagnostics),
                selected = tab == PlayerInfoTab.Diagnostics,
                onClick = { onTabChange(PlayerInfoTab.Diagnostics) },
            )
        }
        Spacer(Modifier.height(18.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (tab) {
                PlayerInfoTab.Information -> {
                    PlayerInfoRow(stringResource(R.string.player_info_title_media), title)
                    PlayerInfoRow(stringResource(R.string.player_info_metadata), sourceLabel)
                    PlayerInfoRow(stringResource(R.string.player_info_file), sanitizedPlaybackSourceName(source.uri))
                    PlayerInfoRow(stringResource(R.string.player_info_source_type), playbackSourceSchemeLabel(source.uri).resolve())
                    PlayerInfoRow(stringResource(R.string.player_info_duration), formatPlaybackPosition(duration))
                    PlayerInfoRow(stringResource(R.string.player_info_video_signal), signal?.displayLabel()?.resolve() ?: stringResource(R.string.common_em_dash))
                    PlayerInfoRow(stringResource(R.string.player_info_video_codec), signal?.codecId?.takeIf(String::isNotBlank) ?: stringResource(R.string.common_em_dash))
                    PlayerInfoRow(stringResource(R.string.player_info_bit_depth), signal?.bitDepth?.let { "$it bit" } ?: stringResource(R.string.common_em_dash))
                    PlayerInfoRow(stringResource(R.string.player_info_audio_track), selectedAudio)
                    PlayerInfoRow(stringResource(R.string.player_info_subtitle_track), selectedSubtitle)
                }
                PlayerInfoTab.Diagnostics -> {
                    PlayerInfoRow(stringResource(R.string.player_info_status), playbackStateInfoLabel(playbackState).resolve())
                    PlayerInfoRow(stringResource(R.string.player_info_position), formatPlaybackPosition(currentPosition))
                    PlayerInfoRow(stringResource(R.string.player_info_total_duration), formatPlaybackPosition(duration))
                    PlayerInfoRow(stringResource(R.string.player_info_speed), playbackSpeedValueLabel(playbackSpeed))
                    PlayerInfoRow("请求后端", playbackBackendLabel(requestedBackend).resolve())
                    PlayerInfoRow("活动后端", playbackBackendLabel(activeBackend).resolve())
                    PlayerInfoRow(stringResource(R.string.player_info_fallback_reason), fallbackReason?.takeIf(String::isNotBlank) ?: stringResource(R.string.common_em_dash))
                    PlayerInfoRow(stringResource(R.string.player_info_transfer), signal?.transfer?.name ?: stringResource(R.string.common_em_dash))
                    PlayerInfoRow(stringResource(R.string.player_info_primaries), signal?.colorPrimaries?.name ?: stringResource(R.string.common_em_dash))
                    PlayerInfoRow(stringResource(R.string.player_info_hdr_static), signal?.hasHdrStaticMetadata?.yesNoLabel()?.resolve() ?: stringResource(R.string.common_em_dash))
                    PlayerInfoRow(stringResource(R.string.player_info_hdr10plus), signal?.hasHdr10PlusMetadata?.yesNoLabel()?.resolve() ?: stringResource(R.string.common_em_dash))
                    PlayerInfoRow(stringResource(R.string.player_info_subtitle_count), subtitles.size.toString())
                    PlayerInfoRow(stringResource(R.string.player_info_audio_count), audioTracks.size.toString())
                }
            }
        }
    }
}

@Composable
private fun PlayerInfoRow(label: String, value: String) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White.copy(alpha = if (isFocused) 0.14f else 0.04f))
            .border(
                width = if (isFocused) 1.dp else 0.dp,
                color = if (isFocused) FocusBorder else Color.Transparent,
                shape = RoundedCornerShape(6.dp),
            )
            .focusable(interactionSource = interactionSource)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            color = TextSecondary,
            style = TvTypography.caption,
            modifier = Modifier.width(118.dp),
        )
        Text(
            text = value.ifBlank { "—" },
            color = TextPrimary,
            style = TvTypography.caption.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

internal fun sanitizedPlaybackSourceName(uri: String): String =
    runCatching {
        val rawName = if (uri.isLocalPlaybackPath()) {
            uri.substringAfterLast('/').substringAfterLast('\\')
        } else {
            Uri.parse(uri).lastPathSegment.orEmpty()
        }
        Uri.decode(rawName).takeIf(String::isNotBlank)
    }.getOrNull() ?: "—"

internal fun playbackSourceSchemeLabel(uri: String): UiText =
    if (uri.isLocalPlaybackPath()) {
        uiText("player_source_local_file", "本地文件")
    } else {
        runCatching { Uri.parse(uri).scheme }
            .getOrNull()
            ?.takeIf(String::isNotBlank)
            ?.uppercase()
            ?.let { UiText("player_source_scheme", listOf(it), it) }
            ?: uiText("player_source_local_file", "本地文件")
    }

private fun String.isLocalPlaybackPath(): Boolean =
    startsWith('/') || matches(Regex("^[A-Za-z]:[\\\\/].*"))

private fun playbackStateInfoLabel(state: PlaybackState): UiText =
    when (state) {
        PlaybackState.Idle -> uiText("player_state_idle", "空闲")
        is PlaybackState.Loading -> uiText("player_state_loading", "加载中")
        is PlaybackState.Playing -> uiText("player_state_playing", "播放中")
        is PlaybackState.Paused -> uiText("player_state_paused", "已暂停")
        is PlaybackState.Buffering -> uiText("player_state_buffering", "缓冲中")
        is PlaybackState.Ended -> uiText("player_state_ended", "已结束")
        is PlaybackState.Error -> uiText("player_state_error", "错误")
    }

private fun Boolean.yesNoLabel(): UiText =
    if (this) uiText("common_yes", "是") else uiText("common_no", "否")

@Composable
internal fun PlayerOptionButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val background = when {
        !enabled -> Color.White.copy(alpha = 0.08f)
        selected -> AnimeRed
        isFocused -> AnimeRed.copy(alpha = 0.78f)
        else -> Color.White.copy(alpha = 0.12f)
    }

    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .playerFocusScale(isFocused, 1.04f)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .onPreviewKeyEvent { event ->
                tvActivateKeyEvent(
                    key = event.key,
                    type = event.type,
                    onActivate = onClick,
                )
            }
            .border(
                width = when {
                    isFocused -> 3.dp
                    selected -> 2.dp
                    else -> 1.dp
                },
                color = if (isFocused) Color.White else Color.White.copy(alpha = 0.14f),
                shape = RoundedCornerShape(8.dp)
            ),
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = background,
            contentColor = TextPrimary,
            disabledContainerColor = background,
            disabledContentColor = TextSecondary.copy(alpha = 0.7f),
        ),
        contentPadding = PaddingValues(horizontal = 18.dp)
    ) {
        Text(
            text = text,
            color = TextPrimary,
            style = TvTypography.body.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ErrorOverlay(
    message: String,
    onRetry: () -> Unit,
    onExit: () -> Unit,
) {
    val retryFocus = rememberInitialFocusHandle(key = message)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(DarkSurface)
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                .padding(26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = playbackErrorTitle().resolve(),
                style = TvTypography.subtitle,
                color = TextPrimary
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = message,
                style = TvTypography.body,
                color = TextSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlayerOptionButton(
                    text = playbackRetryLabel().resolve(),
                    selected = false,
                    onClick = onRetry,
                    modifier = retryFocus.modifier(),
                )
                PlayerOptionButton(
                    text = playbackBackToDetailsLabel().resolve(),
                    selected = false,
                    onClick = onExit,
                )
            }
        }
    }
}

internal fun isConfirmedPlayerExit(lastBackAtMs: Long, nowMs: Long): Boolean =
    lastBackAtMs > 0L && nowMs - lastBackAtMs in 0L..PLAYER_EXIT_CONFIRMATION_WINDOW_MS

internal enum class PlayerMenu {
    Picture,
    Speed,
    Subtitles,
    Audio
}

internal enum class PlayerInfoTab {
    Information,
    Diagnostics,
}

private enum class PlayerChromeFocusTarget {
    Timeline,
    Picture,
    Speed,
    Subtitles,
    Audio,
}

internal const val PLAYER_TIMELINE_TEST_TAG = "player-timeline"

private fun handlePlayerKey(
    event: KeyEvent,
    repeatsDedicatedCommand: Boolean,
    controlsVisible: Boolean,
    hasOpenMenu: Boolean,
    hasSubtitles: Boolean,
    canPlayPreviousEpisode: Boolean,
    canPlayNextEpisode: Boolean,
    viewModel: PlayerViewModel,
    onCloseMenu: () -> Unit,
    onHideControls: () -> Unit,
    onOpenCaptions: () -> Unit,
    onFocusOptions: () -> Unit,
    onToggleInfo: () -> Unit,
    onStop: () -> Unit,
    onNavigateBack: () -> Unit,
): Boolean {
    val intent = event.key.toMiruPlayInputIntent() ?: return false
    val dedicatedAvailable = when (intent) {
        com.miruplay.tv.design.MiruPlayInputIntent.MediaPrevious -> canPlayPreviousEpisode
        com.miruplay.tv.design.MiruPlayInputIntent.MediaNext -> canPlayNextEpisode
        com.miruplay.tv.design.MiruPlayInputIntent.Captions -> hasSubtitles
        else -> true
    }
    if (!dedicatedAvailable) return false

    if (event.type != KeyEventType.KeyDown) {
        return event.type == KeyEventType.KeyUp && intent.isDedicatedPlayerRemoteIntent()
    }
    if (
        intent.isDedicatedPlayerRemoteIntent() &&
        repeatsDedicatedCommand &&
        !intent.allowsPlayerRemoteRepeat()
    ) {
        return true
    }

    val action = intent.tvPlaybackOverlayAction(
        controlsVisible = controlsVisible,
        hasOpenMenu = hasOpenMenu,
    ) ?: return false

    if (action.shouldRefreshTvPlaybackControls(controlsVisible)) {
        viewModel.showControls()
    }

    return when (action) {
        MiruPlayPlaybackInputAction.SeekBack -> {
            viewModel.skipBackward()
            true
        }
        MiruPlayPlaybackInputAction.SeekForward -> {
            viewModel.skipForward()
            true
        }
        MiruPlayPlaybackInputAction.PreviousEpisode -> {
            viewModel.playPreviousEpisode()
            true
        }
        MiruPlayPlaybackInputAction.NextEpisode -> {
            viewModel.playNextEpisode()
            true
        }
        MiruPlayPlaybackInputAction.OpenCaptions -> {
            onOpenCaptions()
            true
        }
        MiruPlayPlaybackInputAction.FocusOptions -> {
            onFocusOptions()
            true
        }
        MiruPlayPlaybackInputAction.ToggleInfo -> {
            onToggleInfo()
            true
        }
        MiruPlayPlaybackInputAction.ShowControls -> true
        MiruPlayPlaybackInputAction.TogglePause -> {
            viewModel.togglePlayback()
            true
        }
        MiruPlayPlaybackInputAction.Resume -> {
            viewModel.resume()
            true
        }
        MiruPlayPlaybackInputAction.Pause -> {
            viewModel.pause()
            true
        }
        MiruPlayPlaybackInputAction.Stop -> {
            onStop()
            true
        }
        MiruPlayPlaybackInputAction.HideControls -> {
            onHideControls()
            true
        }
        MiruPlayPlaybackInputAction.CloseMenu -> {
            onCloseMenu()
            true
        }
        MiruPlayPlaybackInputAction.NavigateBack -> {
            onNavigateBack()
            true
        }
        MiruPlayPlaybackInputAction.Launch -> false
    }
}
