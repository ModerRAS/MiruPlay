@file:Suppress("UnsafeOptInUsageError")

package com.miruplay.tv.player

import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.net.Uri
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MergingMediaSource
import com.miruplay.tv.core.common.Result
import com.miruplay.tv.core.common.logging.MiruLog
import com.miruplay.tv.model.FormatAwareToneMappingPreferences
import com.miruplay.tv.model.MpvNativeDiagnostics
import com.miruplay.tv.model.PlaybackRenderBackend
import com.miruplay.tv.model.PlaybackSource
import com.miruplay.tv.model.PlaybackState
import com.miruplay.tv.model.SubtitleFormat
import com.miruplay.tv.model.SubtitleLanguagePreference
import com.miruplay.tv.model.SubtitleTrack
import com.miruplay.tv.model.ToneMappingRuleSet
import com.miruplay.tv.model.VideoRenderRuleKey
import com.miruplay.tv.model.VideoSignalDescriptor
import com.miruplay.tv.model.defaultToneMappingRuleSet
import com.miruplay.tv.model.normalizeSupportedBackend
import com.miruplay.tv.model.preferredSubtitleTrackIndex
import com.miruplay.tv.repository.PlaybackPreferencesRepository
import com.miruplay.tv.player.ijk.android.MiruIjkAudioTrack
import com.miruplay.tv.player.ijk.android.MiruIjkPlaybackRequest
import com.miruplay.tv.player.ijk.android.MiruIjkPlayerListener
import com.miruplay.tv.player.ijk.android.MiruIjkSurfaceView
import `is`.xyz.mpv.MiruMpvSurfaceView
import `is`.xyz.mpv.subtitle.NativeAssRenderer
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Provider
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ExoTrackSelection(
    val group: Tracks.Group,
    val trackIndex: Int,
)

@UnstableApi
@Singleton
class ExoPlaybackController @Inject constructor(
    @ApplicationContext private val context: Context,
    @StandardPlaybackPlayer
    private val standardExoPlayerProvider: Provider<ExoPlayer>,
    private val dataSourceFactory: PlaybackDataSourceFactory,
    private val httpRequestResolver: PlaybackHttpRequestResolver,
    private val playbackPreferencesRepository: PlaybackPreferencesRepository,
    private val playbackDebugOverrides: PlaybackDebugOverrides,
    private val externalMpvLauncher: AndroidExternalMpvLauncher,
    private val config: PlaybackConfig = PlaybackConfig(),
    private val audioDspRuntimeConfig: AudioDspRuntimeConfig = AudioDspRuntimeConfig(),
) : PlaybackController {
    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var remoteControlSession: MediaSession? = null

    private val _state = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()
    private val _requestedRenderBackend = MutableStateFlow(PlaybackRenderBackend.STANDARD_EXO)
    override val requestedRenderBackend: StateFlow<PlaybackRenderBackend> = _requestedRenderBackend.asStateFlow()
    private val _activeRenderBackend = MutableStateFlow(PlaybackRenderBackend.STANDARD_EXO)
    override val activeRenderBackend: StateFlow<PlaybackRenderBackend> = _activeRenderBackend.asStateFlow()
    private val _currentVideoSignalDescriptor = MutableStateFlow<VideoSignalDescriptor?>(null)
    override val currentVideoSignalDescriptor: StateFlow<VideoSignalDescriptor?> = _currentVideoSignalDescriptor.asStateFlow()
    private val _currentRenderRuleKey = MutableStateFlow(VideoRenderRuleKey.SDR)
    override val currentRenderRuleKey: StateFlow<VideoRenderRuleKey> = _currentRenderRuleKey.asStateFlow()
    private val _currentToneMappingRuleSet = MutableStateFlow(defaultToneMappingRuleSet(VideoRenderRuleKey.SDR))
    override val currentToneMappingRuleSet: StateFlow<ToneMappingRuleSet> = _currentToneMappingRuleSet.asStateFlow()
    private val _sessionRuleOverrides = MutableStateFlow<Map<VideoRenderRuleKey, ToneMappingRuleSet>>(emptyMap())
    override val sessionRuleOverrides: StateFlow<Map<VideoRenderRuleKey, ToneMappingRuleSet>> = _sessionRuleOverrides.asStateFlow()
    private val _fallbackReason = MutableStateFlow<String?>(null)
    override val fallbackReason: StateFlow<String?> = _fallbackReason.asStateFlow()

    private val availableSubtitles = mutableListOf<SubtitleTrack>()
    private val availableAudioTracks = mutableListOf<AudioTrack>()
    private val exoSubtitleSelections = mutableListOf<ExoTrackSelection>()
    private val exoAudioSelections = mutableListOf<ExoTrackSelection>()
    private val embeddedSubtitleTrackIds = mutableListOf<Int>()
    private val embeddedAudioTrackIds = mutableListOf<Int>()
    private var selectedSubtitleTrackIndex: Int? = null
    private var selectedAudioTrackIndex: Int? = null
    private var currentSource: PlaybackSource? = null
    private var autoResumeSeekCalled = false
    private var preferredSubtitleLanguage = SubtitleLanguagePreference.AUTO
    private var subtitleSelectionWasManual = false
    private var playbackPreferences = FormatAwareToneMappingPreferences()
    private var containerSignalDescriptor: VideoSignalDescriptor? = null
    private var sessionState = PlaybackSessionState()
    private val deviceGlEsMajorVersion = resolveDeviceGlEsMajorVersion(context)
    private var signalProbeCompletionJob: Job? = null
    private var externalMpvPlaying: Boolean = false
    private var externalMpvPositionMs: Long = 0L
    private var externalMpvSource: PlaybackSource? = null
    private var embeddedMpvPlaying: Boolean = false
    private var embeddedMpvPositionMs: Long = 0L
    private var embeddedMpvDurationMs: Long = 0L
    private var embeddedMpvSource: PlaybackSource? = null
    private var embeddedMpvPlaybackUri: String? = null
    private var embeddedMpvHostView: ViewGroup? = null
    private var embeddedMpvView: MiruMpvSurfaceView? = null
    private var embeddedMpvPendingLoad: Boolean = false
    private var embeddedMpvPlaybackSpeed: Float = 1.0f
    private var ijkPlaying: Boolean = false
    private var ijkPositionMs: Long = 0L
    private var ijkDurationMs: Long = 0L
    private var ijkSource: PlaybackSource? = null
    private var ijkHostView: ViewGroup? = null
    private var ijkView: MiruIjkSurfaceView? = null
    private var ijkPendingLoad: Boolean = false
    private var ijkPlaybackSpeed: Float = 1.0f
    private var ijkAndroidIo: IjkPlaybackAndroidIo? = null
    private var ijkRequestHeaders: Map<String, String> = emptyMap()
    private val ijkAudioRawStreamIds = mutableListOf<Int>()
    private var ijkSubtitleSession: LibassSubtitleSession? = null
    private var ijkSubtitleOverlay: LibassSubtitleSurfaceView? = null
    private var ijkSubtitlePayloads: List<List<LibassPayload>> = emptyList()
    private var ijkSubtitlePoller: Job? = null
    private var ijkStartupWatchdogJob: Job? = null
    private var ijkVideoWidth = 0
    private var ijkVideoHeight = 0
    private var ijkEmbeddedTextTrackCount = 0
    // ponytail: copy-on-write 避免跨线程锁；写者基本只有 mpv 回调线程，CAS 无竞争。
    private val playbackClockSamples = AtomicReference<List<PlaybackClockSample>>(emptyList())

    private var standardExoPlayer: ExoPlayer? = null
    private var standardListener: Player.Listener? = null
    private var standardAnalyticsListener: AnalyticsListener? = null
    // Playback health (video pipeline + UI jank) behind the debug switch. The libass
    // subtitle monitor flag gates the whole trio: one switch for jank attribution.
    private val videoHealth = VideoHealthMonitor()
    private val uiJank = UiJankMonitor()

    override suspend fun play(source: PlaybackSource) {
        MiruLog.i(
            "ExoPlaybackController",
            "Preparing Exo playback session",
            mapOf(
                "source_uri" to source.uri,
                "source_id" to source.mediaSourceId,
            ),
        )
        playbackPreferences = playbackPreferencesRepository
            .getFormatAwareToneMappingPreferences()
            .normalized()
        audioDspRuntimeConfig.update(playbackPreferencesRepository.getAudioDspConfig())
        audioDspRuntimeConfig.updateMusicMode(playbackPreferencesRepository.getMusicSrcBypassMode())
        audioDspRuntimeConfig.updateAudioBalanceLevel(playbackPreferencesRepository.getAudioBalanceLevel())
        preferredSubtitleLanguage = playbackPreferencesRepository.getPreferredSubtitleLanguage()
        subtitleSelectionWasManual = false
        _requestedRenderBackend.value = sessionState.effectiveRequestedBackend(playbackPreferences.defaultBackend)
        _sessionRuleOverrides.value = sessionState.ruleOverrides
        val httpConfig = httpRequestResolver.configFor(source)
        externalAudioUnsupportedMessage(
            backend = _requestedRenderBackend.value,
            hasExternalAudio = source.externalAudioTracks.isNotEmpty(),
            isWebDav = httpConfig.isWebDav(source.uri),
        )?.let { message ->
            stop(clearSessionState = false)
            withContext(Dispatchers.Main) {
                _requestedRenderBackend.value = sessionState.effectiveRequestedBackend(playbackPreferences.defaultBackend)
                currentSource = source
                _state.value = PlaybackState.Error(source, message)
            }
            return
        }
        refreshRuntimeConfig(null)
        releaseSupersededPlayback()
        if (
            _activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID &&
            !httpConfig.isWebDav(source.uri)
        ) {
            playWithExternalMpv(source)
            return
        }
        signalProbeCompletionJob?.cancel()
        val initialProbeResult = withContext(Dispatchers.IO) {
            runInitialSignalProbe(
                containerTimeoutMs = INITIAL_CONTAINER_SIGNAL_PROBE_TIMEOUT_MS,
                runtimeTimeoutMs = INITIAL_RUNTIME_SIGNAL_PROBE_TIMEOUT_MS,
                containerProbe = {
                    probeContainerVideoSignalDescriptor(
                        context = context,
                        uri = source.uri,
                        httpConfig = httpConfig,
                    )
                },
                runtimeProbe = {
                    probeRuntimeVideoTrackMetadata(
                        context = context,
                        uri = source.uri,
                        httpConfig = httpConfig,
                    )
                },
            )
        }
        containerSignalDescriptor = initialProbeResult.containerValue
            ?: initialProbeResult.runtimeValue?.let(::resolveVideoSignalDescriptor)
        refreshVideoSignalDescriptor(null)
        scheduleContainerSignalProbeCompletionIfNeeded(
            sourceUri = source.uri,
            httpConfig = httpConfig,
            initialProbeResult = initialProbeResult,
        )
        withContext(Dispatchers.Main) {
            currentSource = source
            refreshRuntimeConfig(_currentVideoSignalDescriptor.value)
            dataSourceFactory.setHttpConfig(httpConfig)
            _state.value = PlaybackState.Loading(source)
            MiruLog.i(
                "ExoPlaybackController",
                "Playback started",
                mapOf(
                    "source_uri" to source.uri,
                    "media_source_id" to source.mediaSourceId,
                    "start_position_ms" to source.startPosition.toString(),
                    "subtitle_count" to source.subtitleTracks.size.toString(),
                    "external_audio_count" to source.externalAudioTracks.size.toString(),
                ),
            )

            try {
                if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER) {
                    activateRemoteControlSession()
                    playWithIjk(source, httpConfig)
                    return@withContext
                }
                if (_activeRenderBackend.value == PlaybackRenderBackend.STANDARD_EXO) {
                    remoteControlSession?.isActive = false
                    ensureMediaSessionService()
                } else {
                    activateRemoteControlSession()
                }
                if (
                    _activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED &&
                    !httpConfig.isWebDav(source.uri)
                ) {
                    playWithEmbeddedMpv(source, httpConfig)
                    return@withContext
                }
                val player = if (httpConfig.isWebDav(source.uri)) standardExoPlayer() else activeExoPlayer()
                preparePlayerForPlayback(player)
                startPlaybackHealthForNewPlay()

                val subtitleConfigs = source.subtitleTracks.mapIndexed { index, track ->
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(track.path))
                        .setMimeType(subtitleMimeTypeForFormat(track.format))
                        .setLanguage(track.language)
                        .setLabel(track.title.ifEmpty { track.language })
                        .setSelectionFlags(if (index == 0) C.SELECTION_FLAG_DEFAULT else 0)
                        .build()
                }

                val mediaItemBuilder = MediaItem.Builder()
                    .setUri(source.uri)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(source.uri.substringAfterLast("/").substringBeforeLast("."))
                            .setArtist(source.mediaSourceId)
                            .build(),
                    )
                    .setSubtitleConfigurations(subtitleConfigs)
                val cueEnd = source.cueEndMs
                if (cueEnd != null) {
                    val clipping = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(source.cueStartMs)
                        .setEndPositionMs(cueEnd)
                        .build()
                    mediaItemBuilder.setClippingConfiguration(clipping)
                }
                val mediaItem = mediaItemBuilder.build()

                if (source.externalAudioTracks.isEmpty()) {
                    player.setMediaItem(mediaItem)
                } else {
                    val mediaSourceFactory = standardMediaSourceFactory(player)
                    val mergedSources = buildList {
                        add(mediaSourceFactory.createMediaSource(mediaItem))
                        source.externalAudioTracks.forEach { track ->
                            add(
                                mediaSourceFactory.createMediaSource(
                                    MediaItem.Builder()
                                        .setUri(track.path)
                                        .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).build())
                                        .build(),
                                ),
                            )
                        }
                    }
                    player.setMediaSource(MergingMediaSource(*mergedSources.toTypedArray()))
                }
                if (source.startPosition > 0) {
                    player.seekTo(source.startPosition)
                    autoResumeSeekCalled = true
                }
                player.prepare()
                player.playWhenReady = true
            } catch (e: Exception) {
                MiruLog.e(
                    "ExoPlaybackController",
                    "Failed to start playback",
                    e,
                    mapOf("source_uri" to source.uri),
                )
                _state.value = PlaybackState.Error(source, e.message ?: "Failed to play")
            }
        }
    }

    override suspend fun pause() {
        withContext(Dispatchers.Main) {
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER) {
                ijkPlaying = false
                ijkPositionMs = ijkView?.currentPositionMs() ?: ijkPositionMs
                ijkView?.pausePlayback()
                ijkSource?.let { _state.value = PlaybackState.Paused(it, ijkPositionMs) }
                return@withContext
            }
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID) {
                externalMpvPlaying = false
                val source = externalMpvSource
                if (source != null) {
                    _state.value = PlaybackState.Paused(source, externalMpvPositionMs)
                }
                return@withContext
            }
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED) {
                embeddedMpvPlaying = false
                embeddedMpvView?.pausePlayback()
                val source = embeddedMpvSource
                if (source != null) {
                    _state.value = PlaybackState.Paused(source, embeddedMpvPositionMs)
                }
                return@withContext
            }
            activeExoPlayer().playWhenReady = false
        }
        updateRemoteControlPlaybackState()
    }

    override suspend fun resume() {
        withContext(Dispatchers.Main) {
            getLibassSubtitleSession()?.takeIf { it.isActive }?.onResume()
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER) {
                ijkPlaying = true
                ijkView?.resumePlayback()
                ijkSource?.let { _state.value = PlaybackState.Playing(it, ijkPositionMs) }
                return@withContext
            }
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID) {
                externalMpvPlaying = true
                val source = externalMpvSource
                if (source != null) {
                    _state.value = PlaybackState.Playing(source, externalMpvPositionMs)
                }
                return@withContext
            }
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED) {
                embeddedMpvPlaying = true
                embeddedMpvView?.resumePlayback()
                val source = embeddedMpvSource
                if (source != null) {
                    _state.value = PlaybackState.Playing(source, embeddedMpvPositionMs)
                }
                return@withContext
            }
            activeExoPlayer().playWhenReady = true
        }
        updateRemoteControlPlaybackState()
    }

    override suspend fun seekTo(positionMs: Long) {
        withContext(Dispatchers.Main) {
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER) {
                ijkPositionMs = positionMs.coerceAtLeast(0L)
                ijkView?.seekTo(ijkPositionMs)
                ijkSubtitleSession?.takeIf { selectedSubtitleTrackIndex != null }?.let { session ->
                    session.onSeek(session.currentGeneration(), flushEvents = false)
                    session.submitVideoFrame(ijkPositionMs * 1_000L, ijkVideoWidth, ijkVideoHeight)
                }
                ijkSource?.let { source ->
                    _state.value = if (ijkPlaying) {
                        PlaybackState.Playing(source, ijkPositionMs)
                    } else {
                        PlaybackState.Paused(source, ijkPositionMs)
                    }
                }
                return@withContext
            }
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID) {
                externalMpvPositionMs = positionMs.coerceAtLeast(0L)
                val source = externalMpvSource
                if (source != null) {
                    _state.value = if (externalMpvPlaying) {
                        PlaybackState.Playing(source, externalMpvPositionMs)
                    } else {
                        PlaybackState.Paused(source, externalMpvPositionMs)
                    }
                }
                return@withContext
            }
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED) {
                embeddedMpvPositionMs = positionMs.coerceAtLeast(0L)
                embeddedMpvView?.seekTo(embeddedMpvPositionMs)
                val source = embeddedMpvSource
                if (source != null) {
                    _state.value = if (embeddedMpvPlaying) {
                        PlaybackState.Playing(source, embeddedMpvPositionMs)
                    } else {
                        PlaybackState.Paused(source, embeddedMpvPositionMs)
                    }
                }
                return@withContext
            }
            val player = activeExoPlayer()
            LibassSubtitleRegistry.sessionFor(player)?.let { session ->
                session.onSeek(session.currentGeneration())
            }
            player.seekTo(positionMs)
            val source = currentSource
            if (source != null) {
                val newState = when (_state.value) {
                    is PlaybackState.Playing -> PlaybackState.Playing(source, positionMs)
                    is PlaybackState.Paused -> PlaybackState.Paused(source, positionMs)
                    is PlaybackState.Buffering -> PlaybackState.Buffering(source, positionMs)
                    else -> _state.value
                }
                _state.value = newState
            }
        }
    }

    override suspend fun stop() {
        stop(clearSessionState = true)
    }

    suspend fun stop(clearSessionState: Boolean) {
        withContext(Dispatchers.Main) {
            val currentBackend = _activeRenderBackend.value
            val player = activeExoPlayerOrNull()
            val stopPositionMs = when (currentBackend) {
                PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER ->
                    ijkView?.currentPositionMs() ?: ijkPositionMs
                PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID -> externalMpvPositionMs
                PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED -> embeddedMpvPositionMs
                else -> player?.currentPosition ?: 0L
            }
            currentSource?.let { source ->
                MiruLog.i(
                    "ExoPlaybackController",
                    "Playback stopped",
                    mapOf(
                        "source_uri" to source.uri,
                        "position_ms" to stopPositionMs.toString(),
                    ),
                )
            }
            stopAllPlayers()
            stopPlaybackHealth()
            externalMpvPlaying = false
            externalMpvPositionMs = 0L
            externalMpvSource = null
            embeddedMpvView?.releaseMpv()
            embeddedMpvView = null
            embeddedMpvPlaying = false
            embeddedMpvPositionMs = 0L
            embeddedMpvDurationMs = 0L
            embeddedMpvSource = null
            embeddedMpvPlaybackUri = null
            embeddedMpvPendingLoad = false
            embeddedMpvPlaybackSpeed = 1.0f
            ijkView?.let { view ->
                view.releasePlayer()
                (view.parent as? ViewGroup)?.removeView(view)
            }
            ijkView = null
            ijkPlaying = false
            ijkPositionMs = 0L
            ijkDurationMs = 0L
            ijkSource = null
            ijkPendingLoad = false
            ijkPlaybackSpeed = 1.0f
            ijkStartupWatchdogJob?.cancel()
            ijkStartupWatchdogJob = null
            runCatching { ijkAndroidIo?.close() }
            ijkAndroidIo = null
            ijkRequestHeaders = emptyMap()
            ijkAudioRawStreamIds.clear()
            ijkSubtitlePoller?.cancel()
            ijkSubtitlePoller = null
            ijkSubtitleOverlay?.let { overlay ->
                overlay.unbind()
                (overlay.parent as? ViewGroup)?.removeView(overlay)
            }
            ijkSubtitleOverlay = null
            ijkSubtitleSession?.close()
            ijkSubtitleSession = null
            ijkSubtitlePayloads = emptyList()
            ijkVideoWidth = 0
            ijkVideoHeight = 0
            ijkEmbeddedTextTrackCount = 0
            playbackClockSamples.set(emptyList())
            dataSourceFactory.clearHttpConfig()
            currentSource = null
            autoResumeSeekCalled = false
            availableSubtitles.clear()
            availableAudioTracks.clear()
            exoSubtitleSelections.clear()
            exoAudioSelections.clear()
            embeddedSubtitleTrackIds.clear()
            embeddedAudioTrackIds.clear()
            selectedSubtitleTrackIndex = null
            selectedAudioTrackIndex = null
            subtitleSelectionWasManual = false
            containerSignalDescriptor = null
            _currentVideoSignalDescriptor.value = null
            sessionState = sessionState.afterPlaybackReset(clearSessionState)
            _requestedRenderBackend.value = playbackPreferences.defaultBackend.normalizeSupportedBackend()
            _sessionRuleOverrides.value = sessionState.ruleOverrides
            signalProbeCompletionJob?.cancel()
            signalProbeCompletionJob = null
            refreshRuntimeConfig(null)
            _state.value = PlaybackState.Idle
            remoteControlSession?.isActive = false
        }
    }

    override suspend fun setPlaybackSpeed(speed: Float) {
        withContext(Dispatchers.Main) {
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER) {
                ijkPlaybackSpeed = speed.coerceIn(0.25f, 3.0f)
                ijkView?.setPlaybackSpeed(ijkPlaybackSpeed)
                return@withContext
            }
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID) {
                return@withContext
            }
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED) {
                embeddedMpvPlaybackSpeed = speed.coerceIn(0.25f, 3.0f)
                embeddedMpvView?.let { it.applySessionOptions(embeddedSessionOptions(speed = embeddedMpvPlaybackSpeed)) }
                return@withContext
            }
            activeExoPlayer().setPlaybackSpeed(speed.coerceIn(0.25f, 3.0f))
        }
    }

    override suspend fun setSubtitleTrack(trackIndex: Int?) {
        when (_activeRenderBackend.value) {
            PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER -> withContext(Dispatchers.Main) {
                applyIjkSubtitleSelection(trackIndex, markManual = true)
            }
            PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED -> withContext(Dispatchers.Main) {
                val nativeTrackId = when (trackIndex) {
                    null -> null
                    else -> embeddedSubtitleTrackIds.getOrNull(trackIndex) ?: return@withContext
                }
                embeddedMpvView?.setSubtitleTrack(nativeTrackId)
                selectedSubtitleTrackIndex = trackIndex
                subtitleSelectionWasManual = true
            }
            PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID -> Unit
            else -> selectExoTrack(
                trackType = C.TRACK_TYPE_TEXT,
                trackIndex = trackIndex,
                markSubtitleSelectionManual = true,
            )
        }
    }

    override suspend fun setAudioTrack(trackIndex: Int) {
        when (_activeRenderBackend.value) {
            PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER -> withContext(Dispatchers.Main) {
                val rawStreamIndex = ijkAudioRawStreamIds.getOrNull(trackIndex) ?: return@withContext
                ijkView?.selectAudioRawStream(rawStreamIndex)
                selectedAudioTrackIndex = trackIndex
            }
            PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED -> withContext(Dispatchers.Main) {
                val nativeTrackId = embeddedAudioTrackIds.getOrNull(trackIndex) ?: return@withContext
                embeddedMpvView?.setAudioTrack(nativeTrackId)
                selectedAudioTrackIndex = trackIndex
            }
            PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID -> Unit
            else -> selectExoTrack(C.TRACK_TYPE_AUDIO, trackIndex)
        }
    }

    override fun getAvailableSubtitles(): List<SubtitleTrack> = availableSubtitles.toList()

    override fun getAvailableAudioTracks(): List<AudioTrack> = availableAudioTracks.toList()

    override fun getSelectedSubtitleTrackIndex(): Int? = selectedSubtitleTrackIndex

    override fun getSelectedAudioTrackIndex(): Int? = selectedAudioTrackIndex

    override suspend fun getCurrentPosition(): Long = withContext(Dispatchers.Main) {
        when (_activeRenderBackend.value) {
            PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER -> {
                ijkPositionMs = ijkView?.currentPositionMs() ?: ijkPositionMs
                ijkPositionMs
            }
            PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID -> externalMpvPositionMs
            PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED -> embeddedMpvPositionMs
            else -> activeExoPlayerOrNull()?.currentPosition ?: 0L
        }
    }

    override suspend fun getDuration(): Long = withContext(Dispatchers.Main) {
        when (_activeRenderBackend.value) {
            PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER -> {
                ijkDurationMs = ijkView?.durationMs() ?: ijkDurationMs
                ijkDurationMs
            }
            PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID -> 0L
            PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED -> embeddedMpvDurationMs
            else -> activeExoPlayerOrNull()?.duration ?: 0L
        }
    }

    override fun isPlaying(): Boolean =
        when (_activeRenderBackend.value) {
            PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER -> ijkView?.isPlaybackActive() ?: ijkPlaying
            PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID -> externalMpvPlaying
            PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED -> embeddedMpvPlaying
            else -> activeExoPlayerOrNull()?.isPlaying ?: false
        }

    override fun getPlayer(): Player? =
        when (_activeRenderBackend.value) {
            PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER,
            PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID,
            PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED -> null
            else -> activeExoPlayer()
        }

    override fun getLibassSubtitleSession(): LibassSubtitleSession? = when (_activeRenderBackend.value) {
        PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER -> ijkSubtitleSession
        PlaybackRenderBackend.STANDARD_EXO,
        PlaybackRenderBackend.EXPERIMENTAL_GL,
        -> LibassSubtitleRegistry.sessionFor(activeExoPlayerOrNull())
        else -> null
    }

    override fun usesVlcVideoLayout(): Boolean =
        _activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER ||
            _activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED

    override fun bindVlcVideoHost(hostView: View) {
        val container = hostView as? ViewGroup ?: return
        if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER) {
            // Adding the video SurfaceView from inside the host's layout pass leaves it
            // unmeasured (0x0): no Surface is created, surfaceCreated never fires and IJK is
            // never prepared, so every playback after the first hangs on a black screen.
            // Bind from the message queue, once the host has its real size.
            ijkHostView = container
            if (container.isInLayout) {
                container.post { if (ijkHostView === container) bindIjkVideoHost(container) }
            } else {
                bindIjkVideoHost(container)
            }
            return
        }
        embeddedMpvHostView = container
        val mpvView = ensureEmbeddedMpvView(container)
        if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED) {
            applyEmbeddedMpvSessionOptions(mpvView, speed = embeddedMpvPlaybackSpeed)
            if (embeddedMpvPendingLoad) {
                embeddedMpvSource?.let { source ->
                    MiruLog.i(
                        "EmbeddedMpv",
                        "Rebinding embedded mpv pending load",
                        mapOf(
                            "source_uri" to source.uri,
                            "start_position_ms" to embeddedMpvPositionMs.toString(),
                        ),
                    )
                    mpvView.loadMedia(
                        path = embeddedMpvPlaybackUri ?: source.uri,
                        startPositionMs = embeddedMpvPositionMs,
                        externalSubtitlePaths = source.subtitleTracks.map { it.path },
                        externalAudioPaths = source.externalAudioTracks.map { it.path },
                    )
                }
            }
        }
    }

    private fun bindIjkVideoHost(container: ViewGroup) {
        if (_activeRenderBackend.value != PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER) return
        ijkHostView = container
        val view = ensureIjkView(container)
        ensureIjkSubtitleOverlay(container)
        val source = ijkSource ?: return
        if (ijkPendingLoad || !view.hasActivePlaybackRequest()) {
            loadIjkSource(view, source)
        }
    }

    override fun needsVlcVideoHostBinding(): Boolean =
        when (_activeRenderBackend.value) {
            PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER ->
                ijkPendingLoad || ijkHostView == null
            PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED ->
                embeddedMpvPendingLoad || embeddedMpvHostView == null
            else -> false
        }

    override fun unbindVlcVideoHost() {
        ijkSubtitleOverlay?.let { overlay ->
            overlay.unbind()
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }
        ijkSubtitleOverlay = null
        ijkView?.let(::releaseIjkView)
        ijkView = null
        ijkHostView = null
        ijkPendingLoad = ijkSource != null
        val capturedEmbeddedMpvView = embeddedMpvView
        val capturedEmbeddedMpvHost = embeddedMpvHostView
        capturedEmbeddedMpvView?.let { view ->
            view.releaseMpv()
            (view.parent as? ViewGroup)?.removeView(view)
        }
        if (embeddedMpvView === capturedEmbeddedMpvView && embeddedMpvHostView === capturedEmbeddedMpvHost) {
            embeddedMpvView = null
            embeddedMpvHostView = null
            embeddedMpvPendingLoad = embeddedMpvSource != null
        }
    }

    override suspend fun setRequestedRenderBackend(backend: PlaybackRenderBackend?) {
        withContext(Dispatchers.Main) {
            sessionState = sessionState.withRequestedBackendOverride(backend)
            val requested = sessionState.effectiveRequestedBackend(playbackPreferences.defaultBackend)
            val previousActiveBackend = _activeRenderBackend.value
            val currentPlaybackSource = currentSource
            val currentPlaybackPosition = when (previousActiveBackend) {
                PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER ->
                    ijkView?.currentPositionMs() ?: ijkPositionMs
                PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID -> externalMpvPositionMs
                PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED -> embeddedMpvPositionMs
                else -> activeExoPlayerOrNull()?.currentPosition ?: 0L
            }
            _requestedRenderBackend.value = requested
            refreshRuntimeConfig(_currentVideoSignalDescriptor.value)
            val nextActiveBackend = _activeRenderBackend.value
            if (currentPlaybackSource != null && previousActiveBackend != nextActiveBackend) {
                val resumedSource = currentPlaybackSource.copy(startPosition = currentPlaybackPosition.coerceAtLeast(0L))
                stop(clearSessionState = false)
                play(resumedSource)
            }
        }
    }

    override suspend fun setSessionRuleOverride(ruleKey: VideoRenderRuleKey, ruleSet: ToneMappingRuleSet?) {
        withContext(Dispatchers.Main) {
            sessionState = sessionState.withRuleOverride(ruleKey, ruleSet)
            _sessionRuleOverrides.value = sessionState.ruleOverrides
            refreshRuntimeConfig(_currentVideoSignalDescriptor.value)
        }
    }

    override suspend fun clearSessionRuleOverrides() {
        withContext(Dispatchers.Main) {
            sessionState = sessionState.clearRuleOverrides()
            _sessionRuleOverrides.value = sessionState.ruleOverrides
            refreshRuntimeConfig(_currentVideoSignalDescriptor.value)
        }
    }

    override suspend fun refreshActivePlaybackDebugConfig() {
        withContext(Dispatchers.Main) {
            if (_activeRenderBackend.value == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED) {
                embeddedMpvView?.let { applyEmbeddedMpvSessionOptions(it, speed = embeddedMpvPlaybackSpeed) }
            }
        }
    }

    override fun pendingGlFrameCaptureLabel(): String? =
        playbackDebugOverrides.peekPendingGlFrameCaptureLabel()

    override fun pendingLibVlcNativeSnapshotLabel(): String? = null

    override fun requestLibVlcNativeSnapshot(label: String) = Unit

    override fun currentLibVlcVoutMode(): LibVlcVoutMode? = null

    override fun clearPendingLibVlcNativeSnapshotLabel(label: String) = Unit

    override fun recentPlaybackClockSamples(limit: Int): List<PlaybackClockSample> {
        val safeLimit = limit.coerceIn(1, MAX_PLAYBACK_CLOCK_SAMPLES)
        val samples = playbackClockSamples.get()
        return if (samples.size <= safeLimit) samples else samples.takeLast(safeLimit)
    }

    override fun currentMpvNativeDiagnostics(logLimit: Int): MpvNativeDiagnostics? =
        embeddedMpvView?.snapshotNativeDiagnostics(logLimit)

    override fun clearPendingGlFrameCaptureLabel(label: String) {
        playbackDebugOverrides.clearPendingGlFrameCaptureLabel(label)
    }

    fun release() {
        ijkSubtitlePoller?.cancel()
        ijkSubtitlePoller = null
        ijkSubtitleOverlay?.let { overlay ->
            overlay.unbind()
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }
        ijkSubtitleOverlay = null
        ijkSubtitleSession?.close()
        ijkSubtitleSession = null
        ijkView?.releasePlayer()
        ijkView = null
        ijkHostView = null
        runCatching { ijkAndroidIo?.close() }
        ijkAndroidIo = null
        ijkRequestHeaders = emptyMap()
        embeddedMpvView?.releaseMpv()
        embeddedMpvView = null
        embeddedMpvHostView = null
        standardExoPlayer?.let { player ->
            standardListener?.let(player::removeListener)
            standardAnalyticsListener?.let(player::removeAnalyticsListener)
            releaseLibassSession(player)
            player.release()
        }
        remoteControlSession?.release()
        remoteControlSession = null
        dataSourceFactory.clearHttpConfig()
        standardExoPlayer = null
        standardListener = null
        standardAnalyticsListener = null
    }

    private fun createPlayerListener(player: ExoPlayer) = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!isCurrentPlayer(player)) return
            val source = currentSource
            when (playbackState) {
                Player.STATE_READY -> {
                    if (source == null) return
                    val position = player.currentPosition
                    when (_state.value) {
                        is PlaybackState.Buffering -> {
                            if (autoResumeSeekCalled) {
                                autoResumeSeekCalled = false
                            }
                            _state.value = PlaybackState.Playing(source, position)
                        }
                        is PlaybackState.Playing -> Unit
                        else -> {
                            if (player.playWhenReady) {
                                _state.value = PlaybackState.Playing(source, position)
                            }
                        }
                    }
                }

                Player.STATE_BUFFERING -> {
                    if (source == null) return
                    val current = _state.value
                    if (current is PlaybackState.Playing || current is PlaybackState.Paused) {
                        val currentPosition = when (current) {
                            is PlaybackState.Playing -> current.position
                            is PlaybackState.Paused -> current.position
                            is PlaybackState.Buffering -> current.position
                            else -> 0L
                        }
                        _state.value = PlaybackState.Buffering(source, currentPosition)
                    }
                }

                Player.STATE_ENDED -> {
                    source?.let { _state.value = PlaybackState.Ended(it) }
                }

                Player.STATE_IDLE -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isCurrentPlayer(player)) return
            val source = currentSource
            if (source != null) {
                val position = player.currentPosition
                _state.value = if (player.playbackState == Player.STATE_ENDED) {
                    PlaybackState.Ended(source)
                } else if (isPlaying) {
                    PlaybackState.Playing(source, position)
                } else if (_state.value is PlaybackState.Buffering) {
                    PlaybackState.Buffering(source, position)
                } else {
                    PlaybackState.Paused(source, position)
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!isCurrentPlayer(player)) return
            val source = currentSource
            MiruLog.e(
                "ExoPlaybackController",
                "Player error",
                error,
                mapOf(
                    "source_uri" to source?.uri.orEmpty(),
                    "media_source_id" to source?.mediaSourceId.orEmpty(),
                    "error_code" to error.errorCode.toString(),
                ),
            )
            _state.value = PlaybackState.Error(source, error.localizedMessage ?: "Playback error")
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!isCurrentPlayer(player)) return
            updateAvailableTracks()
            refreshVideoSignalDescriptor(player.videoFormat)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (!isCurrentPlayer(player)) return
            if (autoResumeSeekCalled) {
                autoResumeSeekCalled = false
            }
        }

        override fun onRenderedFirstFrame() {
            if (!isCurrentPlayer(player)) return
            Log.i("ExoPlaybackController", "Video first frame rendered")
            MiruLog.i(
                "ExoPlaybackController",
                "Video first frame rendered",
                mapOf(
                    "source_uri" to currentSource?.uri.orEmpty(),
                    "active_backend" to _activeRenderBackend.value.name,
                    "signal_label" to (_currentVideoSignalDescriptor.value?.displayLabel()?.fallback.orEmpty()),
                ),
            )
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            if (!isCurrentPlayer(player)) return
            Log.i(
                "ExoPlaybackController",
                "Video size changed to ${videoSize.width}x${videoSize.height} ratio=${videoSize.pixelWidthHeightRatio}",
            )
            MiruLog.i(
                "ExoPlaybackController",
                "Video size changed",
                mapOf(
                    "width" to videoSize.width.toString(),
                    "height" to videoSize.height.toString(),
                    "pixel_ratio" to videoSize.pixelWidthHeightRatio.toString(),
                ),
            )
        }
    }

    private fun createAnalyticsListener(player: ExoPlayer) = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMsMs: Long,
        ) {
            if (!isCurrentPlayer(player)) return
            videoHealth.onDecoderInitialized(decoderName)
            MiruLog.i(
                "ExoPlaybackController",
                "Video decoder initialized",
                mapOf(
                    "decoder_name" to decoderName,
                    "position_ms" to eventTime.currentPlaybackPositionMs.toString(),
                    "init_duration_ms" to initializationDurationMsMs.toString(),
                    "source_uri" to currentSource?.uri.orEmpty(),
                    "active_backend" to _activeRenderBackend.value.name,
                ),
            )
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
        ) {
            if (!isCurrentPlayer(player)) return
            refreshVideoSignalDescriptor(format)
            videoHealth.onInputFormat(
                format.sampleMimeType,
                format.codecs,
                format.width,
                format.height,
                format.frameRate,
            )
            MiruLog.i(
                "ExoPlaybackController",
                "Video input format changed",
                mapOf(
                    "sample_mime_type" to format.sampleMimeType.orEmpty(),
                    "codecs" to format.codecs.orEmpty(),
                    "width" to format.width.toString(),
                    "height" to format.height.toString(),
                    "frame_rate" to format.frameRate.toString(),
                    "bitrate" to format.bitrate.toString(),
                    "position_ms" to eventTime.currentPlaybackPositionMs.toString(),
                ),
            )
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long,
        ) {
            if (!isCurrentPlayer(player) || droppedFrames <= 0) return
            videoHealth.onDroppedFrames(droppedFrames)
            MiruLog.w(
                "ExoPlaybackController",
                "Dropped video frames",
                attributes = mapOf(
                    "dropped_frames" to droppedFrames.toString(),
                    "elapsed_ms" to elapsedMs.toString(),
                    "position_ms" to eventTime.currentPlaybackPositionMs.toString(),
                    "source_uri" to currentSource?.uri.orEmpty(),
                ),
            )
        }

        override fun onVideoDecoderReleased(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
        ) {
            if (!isCurrentPlayer(player)) return
            MiruLog.i(
                "ExoPlaybackController",
                "Video decoder released",
                mapOf(
                    "decoder_name" to decoderName,
                    "position_ms" to eventTime.currentPlaybackPositionMs.toString(),
                    "source_uri" to currentSource?.uri.orEmpty(),
                ),
            )
        }

        override fun onAudioUnderrun(
            eventTime: AnalyticsListener.EventTime,
            bufferSize: Int,
            bufferSizeMs: Long,
            elapsedSinceLastFeedMs: Long,
        ) {
            if (!isCurrentPlayer(player)) return
            videoHealth.onAudioUnderrun()
        }

        override fun onVideoCodecError(
            eventTime: AnalyticsListener.EventTime,
            videoCodecError: Exception,
        ) {
            if (!isCurrentPlayer(player)) return
            MiruLog.e(
                "ExoPlaybackController",
                "Video codec error",
                videoCodecError,
                mapOf(
                    "position_ms" to eventTime.currentPlaybackPositionMs.toString(),
                    "source_uri" to currentSource?.uri.orEmpty(),
                    "active_backend" to _activeRenderBackend.value.name,
                ),
            )
        }

        override fun onLoadStarted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) {
            if (!isCurrentPlayer(player) || !shouldLogPlaybackLoad(loadEventInfo, mediaLoadData)) return
            MiruLog.i(
                "ExoPlaybackController",
                "Playback load started",
                mapOf(
                    "uri" to loadEventInfo.uri.toString(),
                    "position" to loadEventInfo.dataSpec.position.toString(),
                    "length" to loadEventInfo.dataSpec.length.toString(),
                    "track_type" to mediaTrackTypeLabel(mediaLoadData.trackType),
                    "position_ms" to eventTime.currentPlaybackPositionMs.toString(),
                ),
            )
        }

        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) {
            if (!isCurrentPlayer(player) || !shouldLogPlaybackLoad(loadEventInfo, mediaLoadData)) return
            MiruLog.i(
                "ExoPlaybackController",
                "Playback load completed",
                mapOf(
                    "uri" to loadEventInfo.uri.toString(),
                    "position" to loadEventInfo.dataSpec.position.toString(),
                    "length" to loadEventInfo.dataSpec.length.toString(),
                    "bytes_loaded" to loadEventInfo.bytesLoaded.toString(),
                    "load_duration_ms" to loadEventInfo.loadDurationMs.toString(),
                    "track_type" to mediaTrackTypeLabel(mediaLoadData.trackType),
                    "position_ms" to eventTime.currentPlaybackPositionMs.toString(),
                ),
            )
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: IOException,
            wasCanceled: Boolean,
        ) {
            if (!isCurrentPlayer(player) || !shouldLogPlaybackLoad(loadEventInfo, mediaLoadData)) return
            MiruLog.e(
                "ExoPlaybackController",
                "Playback load error",
                error,
                mapOf(
                    "uri" to loadEventInfo.uri.toString(),
                    "position" to loadEventInfo.dataSpec.position.toString(),
                    "length" to loadEventInfo.dataSpec.length.toString(),
                    "bytes_loaded" to loadEventInfo.bytesLoaded.toString(),
                    "was_canceled" to wasCanceled.toString(),
                    "track_type" to mediaTrackTypeLabel(mediaLoadData.trackType),
                    "position_ms" to eventTime.currentPlaybackPositionMs.toString(),
                ),
            )
        }
    }

    private fun activateRemoteControlSession() {
        val session = remoteControlSession ?: MediaSession(context, "MiruPlay").also { created ->
            created.setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    controllerScope.launch { resume() }
                }

                override fun onPause() {
                    controllerScope.launch { pause() }
                }

                override fun onFastForward() {
                    controllerScope.launch { seekTo(getCurrentPosition() + REMOTE_FAST_FORWARD_MS) }
                }

                override fun onRewind() {
                    controllerScope.launch { seekTo((getCurrentPosition() - REMOTE_REWIND_MS).coerceAtLeast(0L)) }
                }
            })
            remoteControlSession = created
        }
        session.isActive = true
        updateRemoteControlPlaybackState()
    }

    private fun updateRemoteControlPlaybackState() {
        val positionMs = when (_activeRenderBackend.value) {
            PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER ->
                (ijkView?.currentPositionMs() ?: ijkPositionMs).also { ijkPositionMs = it }
            PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID -> externalMpvPositionMs
            PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED -> embeddedMpvPositionMs
            else -> 0L
        }.coerceAtLeast(0L)
        remoteControlSession?.setPlaybackState(
            android.media.session.PlaybackState.Builder()
                .setState(
                    if (isPlaying()) {
                        android.media.session.PlaybackState.STATE_PLAYING
                    } else {
                        android.media.session.PlaybackState.STATE_PAUSED
                    },
                    positionMs,
                    1f,
                ).setActions(
                android.media.session.PlaybackState.ACTION_PLAY or
                    android.media.session.PlaybackState.ACTION_PAUSE or
                    android.media.session.PlaybackState.ACTION_FAST_FORWARD or
                    android.media.session.PlaybackState.ACTION_REWIND,
            ).build(),
        )
    }

    private fun ensureMediaSessionService() {
        runCatching {
            context.startService(Intent(context, MiruPlayMediaService::class.java))
        }
    }

    private fun stopMediaSessionService() {
        runCatching {
            context.stopService(Intent(context, MiruPlayMediaService::class.java))
        }
    }

    private suspend fun selectExoTrack(
        trackType: Int,
        trackIndex: Int?,
        markSubtitleSelectionManual: Boolean = false,
    ) = withContext(Dispatchers.Main) {
        val player = activeExoPlayer()
        if (trackType == C.TRACK_TYPE_TEXT && trackIndex == null) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(trackType, true)
                .clearOverridesOfType(trackType)
                .build()
            selectedSubtitleTrackIndex = null
            if (markSubtitleSelectionManual) subtitleSelectionWasManual = true
            return@withContext
        }
        val target = when (trackType) {
            C.TRACK_TYPE_TEXT -> exoSubtitleSelections.getOrNull(trackIndex ?: return@withContext)
            C.TRACK_TYPE_AUDIO -> exoAudioSelections.getOrNull(trackIndex ?: return@withContext)
            else -> null
        } ?: return@withContext
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(trackType, false)
            .clearOverridesOfType(trackType)
            .addOverride(TrackSelectionOverride(target.group.mediaTrackGroup, target.trackIndex))
            .build()
        if (trackType == C.TRACK_TYPE_TEXT) {
            selectedSubtitleTrackIndex = trackIndex
            if (markSubtitleSelectionManual) subtitleSelectionWasManual = true
        } else {
            selectedAudioTrackIndex = trackIndex
        }
    }

    private fun updateAvailableTracks() {
        availableSubtitles.clear()
        availableAudioTracks.clear()
        exoSubtitleSelections.clear()
        exoAudioSelections.clear()
        selectedSubtitleTrackIndex = null
        selectedAudioTrackIndex = null

        try {
            val tracks = activeExoPlayer().currentTracks
            for (group in tracks.groups) {
                for (trackInGroup in 0 until group.length) {
                    if (!group.isTrackSupported(trackInGroup)) continue
                    val format = group.getTrackFormat(trackInGroup)
                    when (group.type) {
                        C.TRACK_TYPE_TEXT -> {
                            val trackIndex = availableSubtitles.size
                            availableSubtitles.add(
                                SubtitleTrack(
                                    language = format.language ?: "und",
                                    title = format.label ?: "",
                                    isExternal = false,
                                    path = "",
                                    format = SubtitleFormat.SRT,
                                ),
                            )
                            exoSubtitleSelections.add(ExoTrackSelection(group, trackInGroup))
                            if (group.isTrackSelected(trackInGroup)) selectedSubtitleTrackIndex = trackIndex
                        }

                        C.TRACK_TYPE_AUDIO -> {
                            val trackIndex = availableAudioTracks.size
                            availableAudioTracks.add(
                                AudioTrack(
                                    index = trackIndex,
                                    language = format.language ?: "und",
                                    title = format.label,
                                    codec = format.codecs,
                                ),
                            )
                            exoAudioSelections.add(ExoTrackSelection(group, trackInGroup))
                            if (group.isTrackSelected(trackInGroup)) selectedAudioTrackIndex = trackIndex
                        }
                    }
                }
            }
            applyPreferredExoSubtitleTrack()
        } catch (e: Exception) {
            MiruLog.w("ExoPlaybackController", "Failed to enumerate media tracks", e)
        }
    }

    private fun applyPreferredExoSubtitleTrack() {
        if (subtitleSelectionWasManual) return
        val preferredIndex = preferredSubtitleTrackIndex(availableSubtitles, preferredSubtitleLanguage) ?: return
        if (preferredIndex == selectedSubtitleTrackIndex) return
        val target = exoSubtitleSelections.getOrNull(preferredIndex) ?: return
        val player = activeExoPlayer()
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .addOverride(TrackSelectionOverride(target.group.mediaTrackGroup, target.trackIndex))
            .build()
        selectedSubtitleTrackIndex = preferredIndex
    }

    private fun refreshVideoSignalDescriptor(format: Format?) {
        val runtimeDescriptor = resolveVideoSignalDescriptor(format)
        val mergedDescriptor = mergeVideoSignalDescriptor(
            runtimeDescriptor = runtimeDescriptor,
            containerHint = containerSignalDescriptor,
        )
        val effectiveDescriptor = playbackDebugOverrides.forcedVideoSignalDescriptor ?: when {
            format == null && containerSignalDescriptor == null -> null
            else -> mergedDescriptor
        }
        _currentVideoSignalDescriptor.value = effectiveDescriptor
        refreshRuntimeConfig(effectiveDescriptor)
    }

    private fun refreshRuntimeConfig(signalDescriptor: VideoSignalDescriptor?) {
        val descriptor = signalDescriptor
            ?: playbackDebugOverrides.forcedVideoSignalDescriptor
            ?: VideoSignalDescriptor()
        val baseConfig = resolveToneMappingRuntimeConfig(
            preferences = playbackPreferences.normalized(),
            sessionRuleOverrides = _sessionRuleOverrides.value,
            signalDescriptor = descriptor,
            requestedBackendOverride = _requestedRenderBackend.value,
        )
        val ijkSubtitleFallback = ijkExternalSubtitleFallbackReason(
            hasExternalSubtitles = currentSource?.subtitleTracks?.isNotEmpty() == true,
            libassAvailable = NativeAssRenderer.isAvailable(),
        )
        val config = if (
            baseConfig.activeBackend == PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER &&
            ijkSubtitleFallback != null
        ) {
            baseConfig.copy(
                activeBackend = PlaybackRenderBackend.STANDARD_EXO,
                fallbackReason = ijkSubtitleFallback,
            )
        } else if (
            baseConfig.activeBackend == PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER &&
            audioDspRuntimeConfig.config.enabled
        ) {
            // The pinned IJK artifact was built with FFmpeg --disable-filters. Fall back here
            // instead of claiming that an ignored `af` option applied PEQ/FIR.
            baseConfig.copy(
                activeBackend = PlaybackRenderBackend.STANDARD_EXO,
                fallbackReason = "IJKPlayer native artifact does not include FFmpeg audio filters; DSP uses standard Exo",
            )
        } else if (
            baseConfig.activeBackend == PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID &&
            audioDspRuntimeConfig.config.enabled
        ) {
            baseConfig.copy(
                activeBackend = PlaybackRenderBackend.STANDARD_EXO,
                fallbackReason = "External mpv-android cannot receive MiruPlay DSP filters; DSP uses standard Exo",
            )
        } else if (
            baseConfig.activeBackend == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED &&
            !isAudioDspMpvCompatible(audioDspRuntimeConfig.config)
        ) {
            baseConfig.copy(
                activeBackend = PlaybackRenderBackend.STANDARD_EXO,
                fallbackReason = "Selected DSP output requires the core channel-aware Exo processor",
            )
        } else {
            baseConfig
        }
        _currentRenderRuleKey.value = config.ruleKey
        _currentToneMappingRuleSet.value = config.appliedRuleSet
        _activeRenderBackend.value = config.activeBackend
        _fallbackReason.value = ijkSubtitleStatusFallbackReason(config.fallbackReason)
        if (config.activeBackend != PlaybackRenderBackend.STANDARD_EXO) {
            stopMediaSessionService()
        }
        if (config.activeBackend == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED) {
            embeddedMpvView?.let { view ->
                applyEmbeddedMpvSessionOptions(view, speed = embeddedMpvPlaybackSpeed)
            }
        }
        MiruLog.i(
            "ExoPlaybackController",
            "Tone mapping runtime config refreshed",
            mapOf(
                "signal_label" to descriptor.displayLabel().fallback,
                "signal_kind" to descriptor.signalKind.name,
                "transfer" to descriptor.transfer.name,
                "codec_id" to descriptor.codecId,
                "rule_key" to config.ruleKey.name,
                "requested_backend" to config.requestedBackend.name,
                "active_backend" to config.activeBackend.name,
                "fallback_reason" to config.fallbackReason.orEmpty(),
            ),
        )
    }

    private fun scheduleContainerSignalProbeCompletionIfNeeded(
        sourceUri: String,
        httpConfig: PlaybackHttpRequestConfig,
        initialProbeResult: InitialSignalProbeResult<VideoSignalDescriptor, *>,
    ) {
        if (initialProbeResult.containerCompletedWithinBudget) {
            return
        }
        signalProbeCompletionJob = controllerScope.launch(Dispatchers.IO) {
            val resolvedContainerDescriptor = runCatching {
                probeContainerVideoSignalDescriptor(
                    context = context,
                    uri = sourceUri,
                    httpConfig = httpConfig,
                )
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (currentSource?.uri != sourceUri) {
                    return@withContext
                }
                containerSignalDescriptor = resolvedContainerDescriptor ?: containerSignalDescriptor
                refreshVideoSignalDescriptor(null)
                MiruLog.i(
                    "ExoPlaybackController",
                    "Completed deferred container signal probe",
                    mapOf(
                        "source_uri" to sourceUri,
                        "signal_label" to (_currentVideoSignalDescriptor.value?.displayLabel()?.fallback.orEmpty()),
                        "active_backend" to _activeRenderBackend.value.name,
                    ),
                )
            }
        }
    }

    /**
     * Releases whatever the previous episode left attached before the probe phase runs.
     * The old player keeps a WebDAV streaming connection open; while it lives, every other
     * request to the endpoint (the next episode's probe included) waits in the endpoint queue.
     */
    private suspend fun releaseSupersededPlayback() {
        withContext(Dispatchers.Main) {
            ijkView?.let { view ->
                runCatching { view.currentPositionMs() }.getOrDefault(0L).takeIf { it > 0L }?.let {
                    ijkPositionMs = it
                }
                runCatching { view.releasePlayer() }
            }
            runCatching { ijkAndroidIo?.close() }
            ijkAndroidIo = null
            embeddedMpvView?.releaseMpv()
            standardPlayerOrNull()?.let(::preparePlayerForPlayback)
        }
    }

    private suspend fun playWithExternalMpv(source: PlaybackSource) {
        withContext(Dispatchers.Main) {
            currentSource = source
            externalMpvSource = source
            externalMpvPositionMs = source.startPosition.coerceAtLeast(0L)
            _state.value = PlaybackState.Loading(source)
            when (val launchResult = externalMpvLauncher.launch(source)) {
                is Result.Success -> {
                    externalMpvPlaying = true
                    _state.value = PlaybackState.Playing(source, externalMpvPositionMs)
                }
                is Result.Error -> {
                    externalMpvPlaying = false
                    _state.value = PlaybackState.Error(source, launchResult.error.toUserMessage())
                }
            }
        }
    }

    private suspend fun playWithIjk(
        source: PlaybackSource,
        httpConfig: PlaybackHttpRequestConfig,
    ) {
        currentSource = source
        ijkSource = source
        ijkPositionMs = source.startPosition.coerceAtLeast(0L)
        ijkDurationMs = 0L
        ijkPlaying = false
        ijkPendingLoad = true
        ijkPlaybackSpeed = 1.0f
        availableSubtitles.clear()
        availableAudioTracks.clear()
        ijkAudioRawStreamIds.clear()
        ijkSubtitlePoller?.cancel()
        ijkSubtitlePoller = null
        ijkSubtitleSession?.close()
        ijkSubtitleSession = null
        // Keep the overlay view attached across plays: removing it here destroys its
        // Surface (and with it the libass target). Rebind it to the new session below.
        ijkSubtitleOverlay?.let { overlay -> overlay.unbind() }
        ijkSubtitlePayloads = emptyList()
        ijkVideoWidth = 0
        ijkVideoHeight = 0
        ijkEmbeddedTextTrackCount = 0
        selectedSubtitleTrackIndex = null
        selectedAudioTrackIndex = null
        runCatching { ijkAndroidIo?.close() }
        ijkRequestHeaders = httpConfig.headersFor(source.uri)
        ijkAndroidIo = IjkPlaybackAndroidIo(
            dataSourceFactory = dataSourceFactory,
            requestHeaders = ijkRequestHeaders,
        )
        ijkSubtitlePayloads = loadIjkExternalSubtitlePayloads(source, httpConfig)
        val loadedPairs = ijkSubtitlePayloads.mapIndexedNotNull { index, payloads ->
            val track = source.subtitleTracks.getOrNull(index) ?: return@mapIndexedNotNull null
            track.takeIf { payloads.isNotEmpty() }?.let { it to payloads }
        }
        ijkSubtitlePayloads = loadedPairs.map { it.second }
        availableSubtitles += loadedPairs.map { it.first }
        if (availableSubtitles.isNotEmpty() && NativeAssRenderer.isAvailable()) {
            val newSession = LibassSubtitleSession(
                monitorProvider = libassSubtitleMonitorProvider {
                    playbackDebugOverrides.libassSubtitleMonitorEnabled
                },
            )
            // Assign the field BEFORE wiring the overlay: ensureIjkSubtitleOverlay reads
            // ijkSubtitleSession and would otherwise see null and skip overlay creation.
            ijkSubtitleSession = newSession
            newSession.beginMedia()
            val existingOverlay = ijkSubtitleOverlay
            if (existingOverlay != null) {
                existingOverlay.bind(newSession)
            } else {
                ijkHostView?.let(::ensureIjkSubtitleOverlay)
            }
            startIjkSubtitleClock()
        }
        if (!subtitleSelectionWasManual) {
            preferredSubtitleTrackIndex(availableSubtitles, preferredSubtitleLanguage)?.let { preferredIndex ->
                if (preferredIndex != selectedSubtitleTrackIndex) {
                    applyIjkSubtitleSelection(preferredIndex, markManual = false)
                }
            }
        }
        _state.value = PlaybackState.Loading(source)
        ijkHostView?.let { host ->
            loadIjkSource(ensureIjkView(host), source)
        }
        startIjkStartupWatchdog(source)
    }

    private fun startIjkStartupWatchdog(source: PlaybackSource) {
        ijkStartupWatchdogJob?.cancel()
        ijkStartupWatchdogJob = controllerScope.launch {
            delay(IJK_STARTUP_TIMEOUT_MS)
            if (ijkPlaying || ijkSource !== source) return@launch
            val view = ijkView
            MiruLog.w(
                "IjkPlayback",
                "IJK playback did not prepare in time",
                attributes = mapOf(
                    "source_uri" to source.uri,
                    "host_bound" to (ijkHostView != null).toString(),
                    "view_attached" to (view?.isAttachedToWindow == true).toString(),
                    "view_width" to (view?.width ?: 0).toString(),
                    "view_height" to (view?.height ?: 0).toString(),
                    "surface_usable" to (view?.hasUsableSurface() == true).toString(),
                ),
            )
            _state.value = PlaybackState.Error(source, IJK_STARTUP_ERROR_MESSAGE)
        }
    }

    private suspend fun loadIjkExternalSubtitlePayloads(
        source: PlaybackSource,
        httpConfig: PlaybackHttpRequestConfig,
    ): List<List<LibassPayload>> = withContext(Dispatchers.IO) {
        source.subtitleTracks.map { track ->
            readIjkExternalSubtitleBytes(
                dataSourceFactory = dataSourceFactory,
                isWebDavUri = httpConfig.isWebDav(track.path),
                requestHeaders = ijkRequestHeaders,
                path = track.path,
            )?.let { bytes -> parseExternalSubtitlePayloads(bytes, track.format) }.orEmpty()
        }
    }


    private fun loadIjkSource(view: MiruIjkSurfaceView, source: PlaybackSource) {
        ijkPendingLoad = false
        view.load(
            MiruIjkPlaybackRequest(
                uri = source.uri,
                startPositionMs = ijkPositionMs,
                headers = ijkRequestHeaders,
                androidIo = ijkAndroidIo,
                hardwareDecode = true,
                audioDspOptions = buildAudioDspIjkOptions(audioDspRuntimeConfig.config),
            ),
        )
        view.setPlaybackSpeed(ijkPlaybackSpeed)
    }

    private fun ensureIjkView(container: ViewGroup): MiruIjkSurfaceView {
        val existing = ijkView
        if (existing != null) {
            if (existing.parent === container) return existing
            // A SurfaceView must not be moved between hosts: its Surface dies with the old
            // window and never comes back, leaving playback stuck without a picture. Rebuild it.
            releaseIjkView(existing)
        }
        return MiruIjkSurfaceView(context).also { view ->
            view.listener = object : MiruIjkPlayerListener {
                override fun onPrepared(durationMs: Long, width: Int, height: Int) {
                    val activeSource = ijkSource ?: return
                    ijkDurationMs = durationMs.coerceAtLeast(0L)
                    ijkPositionMs = view.currentPositionMs()
                    ijkVideoWidth = width.coerceAtLeast(0)
                    ijkVideoHeight = height.coerceAtLeast(0)
                    ijkEmbeddedTextTrackCount = view.textTrackCount()
                    if (ijkEmbeddedTextTrackCount > 0) {
                        MiruLog.w(
                            "IjkPlayback",
                            "Embedded text tracks detected but IJK renders no subtitles",
                            attributes = mapOf(
                                "embedded_text_track_count" to ijkEmbeddedTextTrackCount.toString(),
                                "source_uri" to activeSource.uri,
                            ),
                        )
                        _fallbackReason.value = ijkSubtitleStatusFallbackReason(_fallbackReason.value)
                    }
                    ijkPlaying = true
                    ijkStartupWatchdogJob?.cancel()
                    ijkStartupWatchdogJob = null
                    _state.value = PlaybackState.Playing(activeSource, ijkPositionMs)
                    ijkSubtitleSession?.takeIf { selectedSubtitleTrackIndex != null }?.let { session ->
                        session.submitVideoFrame(ijkPositionMs * 1_000L, ijkVideoWidth, ijkVideoHeight)
                    }
                    updateRemoteControlPlaybackState()
                    MiruLog.i(
                        "IjkPlayback",
                        "IJK player prepared",
                        mapOf(
                            "duration_ms" to ijkDurationMs.toString(),
                            "width" to width.toString(),
                            "height" to height.toString(),
                        ),
                    )
                }

                override fun onBufferingChanged(buffering: Boolean) {
                    val activeSource = ijkSource ?: return
                    ijkPositionMs = view.currentPositionMs()
                    _state.value = if (buffering) {
                        PlaybackState.Buffering(activeSource, ijkPositionMs)
                    } else if (ijkPlaying) {
                        PlaybackState.Playing(activeSource, ijkPositionMs)
                    } else {
                        PlaybackState.Paused(activeSource, ijkPositionMs)
                    }
                }

                override fun onCompletion() {
                    val activeSource = ijkSource ?: return
                    ijkPlaying = false
                    ijkPositionMs = view.currentPositionMs()
                    _state.value = PlaybackState.Ended(activeSource)
                    updateRemoteControlPlaybackState()
                }

                override fun onError(code: Int, extra: Int) {
                    val activeSource = ijkSource
                    ijkPlaying = false
                    _state.value = PlaybackState.Error(
                        activeSource,
                        "ijkplayer 播放失败 ($code/$extra)",
                    )
                    updateRemoteControlPlaybackState()
                }

                override fun onAudioTracksChanged(
                    tracks: List<MiruIjkAudioTrack>,
                    selectedRawStreamIndex: Int?,
                ) {
                    availableAudioTracks.clear()
                    ijkAudioRawStreamIds.clear()
                    tracks.forEachIndexed { index, track ->
                        ijkAudioRawStreamIds += track.rawStreamIndex
                        availableAudioTracks += AudioTrack(
                            index = index,
                            language = track.language,
                            title = track.details,
                            codec = null,
                        )
                    }
                    selectedAudioTrackIndex = selectedRawStreamIndex?.let(ijkAudioRawStreamIds::indexOf)
                        ?.takeIf { it >= 0 }
                }
            }
            ijkView = view
            addIjkVideoView(container, view)
        }
    }

    private fun addIjkVideoView(container: ViewGroup, view: MiruIjkSurfaceView) {
        (view.parent as? ViewGroup)?.removeView(view)
        container.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        // A SurfaceView added during the host's layout pass is never measured (0x0), so it gets
        // no Surface. Ask for another layout pass instead of waiting for a callback that never comes.
        view.requestLayout()
        container.requestLayout()
    }

    private fun releaseIjkView(view: MiruIjkSurfaceView) {
        // Keep the position so a rebuilt SurfaceView resumes instead of restarting.
        runCatching { view.currentPositionMs() }.getOrDefault(0L).takeIf { it > 0L }?.let {
            ijkPositionMs = it
        }
        runCatching { view.releasePlayer() }
        (view.parent as? ViewGroup)?.removeView(view)
        if (ijkView === view) {
            ijkView = null
            ijkPendingLoad = ijkSource != null
        }
    }

    private fun applyIjkSubtitleSelection(trackIndex: Int?, markManual: Boolean) {
        val session = ijkSubtitleSession
        val resolved = resolveIjkSubtitleTrackSelection(trackIndex, ijkSubtitlePayloads.size)
        if (resolved == null) {
            // Unselectable (closed, or embedded/unknown track IJK cannot render): stay closed.
            session?.deactivate(session.currentGeneration())
            selectedSubtitleTrackIndex = null
            if (markManual) subtitleSelectionWasManual = true
            MiruLog.i(
                "IjkSubtitle",
                "Subtitle selection closed/unselectable",
                mapOf(
                    "requested" to trackIndex?.toString().orEmpty(),
                    "session" to (session != null).toString(),
                ),
            )
            return
        }
        if (session == null) {
            selectedSubtitleTrackIndex = null
            if (markManual) subtitleSelectionWasManual = true
            MiruLog.w(
                "IjkSubtitle",
                "Subtitle selected but no libass session",
                null,
                emptyMap(),
            )
            return
        }
        val generation = session.currentGeneration()
        session.deactivate(generation)
        session.startTrack(generation, null)
        ijkSubtitlePayloads[resolved].forEach { payload -> session.acceptPayload(generation, payload) }
        val eventCount = ijkSubtitlePayloads[resolved].count { it is LibassPayload.Event }
        session.submitVideoFrame(ijkPositionMs.coerceAtLeast(0L) * 1_000L, ijkVideoWidth, ijkVideoHeight)
        selectedSubtitleTrackIndex = resolved
        if (markManual) subtitleSelectionWasManual = true
        MiruLog.i(
            "IjkSubtitle",
            "Subtitle track selected",
            mapOf(
                "index" to resolved.toString(),
                "generation" to generation.toString(),
                "payload_count" to ijkSubtitlePayloads[resolved].size.toString(),
                "event_count" to eventCount.toString(),
                "session_active" to session.isActive.toString(),
                "video_size" to "${ijkVideoWidth}x${ijkVideoHeight}",
            ),
        )
    }

    private fun ensureIjkSubtitleOverlay(container: ViewGroup) {
        val session = ijkSubtitleSession ?: return
        val existingOverlay = ijkSubtitleOverlay
        if (existingOverlay != null) {
            if (ijkSubtitleOverlayAction(existingOverlay.parent, container) == IjkSubtitleOverlayAction.REBIND) {
                // Same host: keep the view (and its live surface), rebind the session.
                existingOverlay.bind(session)
                return
            }
            // Different host: a destroyed SurfaceView must not be moved across hosts.
            // Tear it down and create a fresh overlay bound to the current session.
            existingOverlay.unbind()
            (existingOverlay.parent as? ViewGroup)?.removeView(existingOverlay)
            ijkSubtitleOverlay = null
        }
        val overlay = LibassSubtitleSurfaceView(container.context).also { created ->
            created.bind(session)
            container.addView(
                created,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            created.bringToFront()
        }
        ijkSubtitleOverlay = overlay
        MiruLog.i(
            "IjkSubtitle",
            "Libass overlay attached to IJK host",
            mapOf(
                "created" to "true",
                "host_identity" to "${System.identityHashCode(container)}",
                "host_child_count" to container.childCount.toString(),
                "overlay_index" to container.indexOfChild(overlay).toString(),
            ),
        )
    }

    override fun currentLibassSubtitleMonitorSnapshot(): LibassSubtitleMonitorSnapshot? =
        getLibassSubtitleSession()?.currentMonitorSnapshot()?.let { snapshot ->
            snapshot.copy(activeBackend = _activeRenderBackend.value.name)
        }

    override fun currentPlaybackHealthSnapshot(): PlaybackHealthSnapshot? {
        val video = videoHealth.snapshot()
        val ui = uiJank.snapshot()
        if (video == null && ui == null) return null
        return PlaybackHealthSnapshot(
            backend = _activeRenderBackend.value.name,
            video = video ?: VideoHealthSnapshot(),
            ui = ui ?: UiJankSnapshot(),
        )
    }

    private fun startIjkSubtitleClock() {
        ijkSubtitlePoller?.cancel()
        if (ijkSubtitleSession == null) return
        ijkSubtitlePoller = controllerScope.launch {
            while (isActive) {
                val expectedTickWallNs = android.os.SystemClock.elapsedRealtimeNanos() +
                    IJK_SUBTITLE_CLOCK_INTERVAL_MS * 1_000_000L
                delay(IJK_SUBTITLE_CLOCK_INTERVAL_MS)
                if (selectedSubtitleTrackIndex == null) continue
                val session = ijkSubtitleSession ?: break
                val positionMs = (ijkView?.currentPositionMs() ?: ijkPositionMs).coerceAtLeast(0L)
                ijkPositionMs = positionMs
                submitIjkSubtitleClockFrame(
                    session = session,
                    positionMs = positionMs,
                    storageWidth = ijkVideoWidth,
                    storageHeight = ijkVideoHeight,
                    expectedTickWallNs = expectedTickWallNs,
                )
            }
        }
    }

    private fun ijkSubtitleStatusFallbackReason(base: String?): String? {
        if (_activeRenderBackend.value != PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER) return base
        if (ijkEmbeddedTextTrackCount <= 0) return base
        val embeddedMessage = "IJK 播放器暂不渲染内嵌字幕轨道（检测到 $ijkEmbeddedTextTrackCount 条）"
        if (base?.contains("内嵌字幕") == true) return base
        return if (base.isNullOrBlank()) embeddedMessage else "$base；$embeddedMessage"
    }

    private fun playWithEmbeddedMpv(
        source: PlaybackSource,
        httpConfig: PlaybackHttpRequestConfig,
    ) {
        currentSource = source
        embeddedMpvSource = source
        embeddedMpvPlaybackUri = httpConfig.libVlcUriFor(source.uri)
        embeddedMpvPositionMs = source.startPosition.coerceAtLeast(0L)
        embeddedMpvDurationMs = 0L
        embeddedMpvPlaying = false
        embeddedMpvPendingLoad = true
        val boundHost = embeddedMpvHostView
        val host = boundHost?.takeIf(::isEmbeddedMpvHostReady)
        if (host == null) {
            MiruLog.i(
                "EmbeddedMpv",
                "Deferring embedded mpv load until host is ready",
                mapOf(
                    "has_host" to (boundHost != null).toString(),
                    "host_attached" to (boundHost?.isAttachedToWindow == true).toString(),
                    "host_width" to (boundHost?.width ?: 0).toString(),
                    "host_height" to (boundHost?.height ?: 0).toString(),
                ),
            )
            _state.value = PlaybackState.Loading(source)
            return
        }
        val mpvView = ensureEmbeddedMpvView(host)
        applyEmbeddedMpvSessionOptions(mpvView, speed = embeddedMpvPlaybackSpeed)
        MiruLog.i(
            "EmbeddedMpv",
            "Requesting embedded mpv load",
            mapOf(
                "source_uri" to source.uri,
                "start_position_ms" to embeddedMpvPositionMs.toString(),
            ),
        )
        mpvView.loadMedia(
            path = embeddedMpvPlaybackUri ?: source.uri,
            startPositionMs = embeddedMpvPositionMs,
            externalSubtitlePaths = source.subtitleTracks.map { it.path },
            externalAudioPaths = source.externalAudioTracks.map { it.path },
        )
    }

    private fun ensureEmbeddedMpvView(container: ViewGroup): MiruMpvSurfaceView {
        embeddedMpvView?.let { existing ->
            if (existing.parent !== container) {
                (existing.parent as? ViewGroup)?.removeView(existing)
                container.removeAllViews()
                container.addView(
                    existing,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
            return existing
        }
        val created = MiruMpvSurfaceView(container.context).apply {
            onTracksChanged = { view -> refreshEmbeddedMpvTracks(view) }
            onStateChanged = { snapshot ->
                embeddedMpvPositionMs = snapshot.positionMs
                embeddedMpvDurationMs = snapshot.durationMs
                recordPlaybackClockSample(snapshot)
                embeddedMpvSource?.let { source ->
                    val resolved = resolveEmbeddedMpvStartupState(
                        source = source,
                        snapshot = snapshot,
                        wasPlaying = embeddedMpvPlaying,
                    )
                    embeddedMpvPlaying = resolved.isPlaying
                    if (shouldPublishEmbeddedMpvStateChange(_state.value, resolved.playbackState)) {
                        _state.value = resolved.playbackState
                    }
                }
            }
            onFileLoaded = {
                embeddedMpvPendingLoad = false
                embeddedMpvSource?.let { source ->
                    val nativeProperties = embeddedMpvView
                        ?.snapshotNativeDiagnostics(logLimit = 1)
                        ?.properties
                        ?.associate { it.name to it.value.orEmpty() }
                        .orEmpty()
                    MiruLog.i(
                        "EmbeddedMpv",
                        "Embedded mpv file loaded",
                        mapOf(
                            "source_uri" to source.uri,
                            "position_ms" to embeddedMpvPositionMs.toString(),
                            "vo" to nativeProperties["vo"].orEmpty(),
                            "hwdec_current" to nativeProperties["hwdec-current"].orEmpty(),
                            "video_codec" to nativeProperties["video-codec"].orEmpty(),
                            "video_pixelformat" to nativeProperties["video-params/pixelformat"].orEmpty(),
                            "video_hw_pixelformat" to nativeProperties["video-params/hw-pixelformat"].orEmpty(),
                        ),
                    )
                    embeddedMpvPlaying = false
                    _state.value = PlaybackState.Buffering(source, embeddedMpvPositionMs)
                }
            }
            onPlaybackRestart = {
                embeddedMpvPendingLoad = false
                embeddedMpvPlaying = true
                embeddedMpvSource?.let { source ->
                    MiruLog.i(
                        "EmbeddedMpv",
                        "Embedded mpv playback restart",
                        mapOf(
                            "source_uri" to source.uri,
                            "position_ms" to embeddedMpvPositionMs.toString(),
                        ),
                    )
                    _state.value = PlaybackState.Playing(source, embeddedMpvPositionMs)
                }
            }
            ensureInitialized()
        }
        container.removeAllViews()
        container.addView(
            created,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        embeddedMpvView = created
        return created
    }

    private fun refreshEmbeddedMpvTracks(view: MiruMpvSurfaceView) {
        val tracks = view.subtitleTracks()
        availableSubtitles.clear()
        embeddedSubtitleTrackIds.clear()
        selectedSubtitleTrackIndex = null
        tracks.forEach { track ->
            val index = availableSubtitles.size
            availableSubtitles.add(
                SubtitleTrack(
                    language = track.language,
                    title = track.title,
                    isExternal = track.external,
                    path = "",
                    format = when (track.codec.lowercase()) {
                        "ass" -> SubtitleFormat.ASS
                        "ssa" -> SubtitleFormat.SSA
                        "webvtt" -> SubtitleFormat.VTT
                        else -> SubtitleFormat.SRT
                    },
                ),
            )
            embeddedSubtitleTrackIds.add(track.id)
            if (track.selected) selectedSubtitleTrackIndex = index
        }
        if (!subtitleSelectionWasManual) {
            val preferredIndex = preferredSubtitleTrackIndex(availableSubtitles, preferredSubtitleLanguage)
            val nativeTrackId = preferredIndex?.let(embeddedSubtitleTrackIds::getOrNull)
            if (preferredIndex != null && preferredIndex != selectedSubtitleTrackIndex && nativeTrackId != null) {
                view.setSubtitleTrack(nativeTrackId)
                selectedSubtitleTrackIndex = preferredIndex
            }
        }

        availableAudioTracks.clear()
        embeddedAudioTrackIds.clear()
        selectedAudioTrackIndex = null
        view.audioTracks().forEach { track ->
            val index = availableAudioTracks.size
            availableAudioTracks.add(
                AudioTrack(
                    index = index,
                    language = track.language,
                    title = track.title,
                    codec = track.codec,
                ),
            )
            embeddedAudioTrackIds.add(track.id)
            if (track.selected) selectedAudioTrackIndex = index
        }
    }

    private fun recordPlaybackClockSample(snapshot: MiruMpvSurfaceView.StateSnapshot) {
        playbackClockSamples.updateAndGet { current ->
            (current + PlaybackClockSample(
                monotonicTimestampMs = android.os.SystemClock.elapsedRealtime(),
                positionMs = snapshot.positionMs,
                durationMs = snapshot.durationMs,
                paused = snapshot.paused,
                eofReached = snapshot.eofReached,
            )).takeLast(MAX_PLAYBACK_CLOCK_SAMPLES)
        }
    }

    private fun applyEmbeddedMpvSessionOptions(
        mpvView: MiruMpvSurfaceView,
        speed: Float = embeddedMpvPlaybackSpeed,
    ) {
        val options = embeddedSessionOptions(speed = speed)
        if (!mpvView.applySessionOptions(options)) {
            return
        }
        MiruLog.i(
            "EmbeddedMpv",
            "Applying embedded mpv session options",
            mapOf(
                "vo" to options.vo,
                "hwdec" to options.hwdec,
                "profile" to options.profile,
                "target_prim" to options.targetPrim.orEmpty(),
                "target_trc" to options.targetTrc.orEmpty(),
                "target_peak" to options.targetPeak?.toString().orEmpty(),
                "hdr_reference_white" to options.hdrReferenceWhite?.toString().orEmpty(),
                "tone_mapping" to options.toneMapping.orEmpty(),
                "tone_mapping_param" to options.toneMappingParam?.toString().orEmpty(),
                "hdr_compute_peak" to options.hdrComputePeak?.toString().orEmpty(),
                "hdr_peak_percentile" to options.hdrPeakPercentile?.toString().orEmpty(),
                "hdr_peak_decay_rate" to options.hdrPeakDecayRate?.toString().orEmpty(),
                "hdr_scene_threshold_low" to options.hdrSceneThresholdLow?.toString().orEmpty(),
                "hdr_scene_threshold_high" to options.hdrSceneThresholdHigh?.toString().orEmpty(),
                "hdr_contrast_recovery" to options.hdrContrastRecovery?.toString().orEmpty(),
                "saturation" to options.saturation?.toString().orEmpty(),
                "gamut_mapping_mode" to options.gamutMappingMode.orEmpty(),
                "deband" to options.deband.toString(),
                "shader_count" to options.shaderPaths.size.toString(),
                "shader_names" to options.shaderPaths.joinToString("|") { java.io.File(it).name },
            ),
        )
    }

    private fun embeddedSessionOptions(speed: Float = embeddedMpvPlaybackSpeed): MiruMpvSurfaceView.SessionOptions {
        val ruleSet = _currentToneMappingRuleSet.value
        val shaderDir = File(context.getExternalFilesDir(null), "mpv/shaders/active")
        val shaderPaths = shaderDir
            .takeIf { it.isDirectory }
            ?.listFiles()
            ?.filter { it.isFile && (it.extension.equals("glsl", true) || it.extension.equals("hook", true)) }
            ?.sortedBy { it.name }
            ?.map { it.absolutePath }
            .orEmpty()
        return buildEmbeddedMpvSessionOptions(
            ruleSet = ruleSet,
            shaderPaths = shaderPaths,
            speed = speed,
            glEsMajorVersion = deviceGlEsMajorVersion,
            debugConfig = playbackDebugOverrides.embeddedMpvDebugConfig,
            audioDspConfig = audioDspRuntimeConfig.config,
        )
    }

    private fun standardMediaSourceFactory(player: ExoPlayer): DefaultMediaSourceFactory {
        val libassSession = checkNotNull(LibassSubtitleRegistry.sessionFor(player))
        return DefaultMediaSourceFactory(
            ZlibSubtitleProtectingDataSourceFactory(dataSourceFactory),
            ZlibSubtitleExtractorsFactory(
                session = libassSession,
                nativeAvailable = NativeAssRenderer::isAvailable,
            ),
        ).experimentalParseSubtitlesDuringExtraction(false)
    }

    private fun activeExoPlayer(): ExoPlayer = standardExoPlayer()

    private fun activeExoPlayerOrNull(): ExoPlayer? = standardPlayerOrNull()

    private fun isCurrentPlayer(player: ExoPlayer): Boolean =
        player === standardPlayerOrNull()

    private fun stopAllPlayers() {
        standardPlayerOrNull()?.let(::preparePlayerForPlayback)
    }

    private fun preparePlayerForPlayback(player: ExoPlayer) {
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
        LibassSubtitleRegistry.sessionFor(player)?.let { session ->
            session.beginMedia()
            session.videoFrameHook = { videoHealth.onFrameRendered() }
            session.healthProvider = { currentPlaybackHealthSnapshot() }
        }
    }

    private fun startPlaybackHealthForNewPlay() {
        if (playbackDebugOverrides.libassSubtitleMonitorEnabled) {
            videoHealth.start()
            uiJank.start()
        } else {
            videoHealth.stop()
            uiJank.stop()
        }
    }

    private fun stopPlaybackHealth() {
        // Retain snapshots for post-mortem inspection via WebControl/HUD.
        videoHealth.stop()
        uiJank.stop()
    }

    private fun releaseLibassSession(player: ExoPlayer) {
        LibassSubtitleRegistry.release(player)?.let { session ->
            player.clearVideoFrameMetadataListener(session)
            session.close()
        }
    }

    private fun standardExoPlayer(): ExoPlayer {
        standardExoPlayer?.let { return it }
        val player = standardExoPlayerProvider.get()
        val listener = createPlayerListener(player)
        val analyticsListener = createAnalyticsListener(player)
        player.addListener(listener)
        player.addAnalyticsListener(analyticsListener)
        standardExoPlayer = player
        standardListener = listener
        standardAnalyticsListener = analyticsListener
        return player
    }

    private fun standardPlayerOrNull(): ExoPlayer? = standardExoPlayer
}

internal fun ijkSubtitleOverlayAction(
    existingOverlayParent: Any?,
    host: Any,
): IjkSubtitleOverlayAction = when {
    existingOverlayParent == null -> IjkSubtitleOverlayAction.CREATE
    existingOverlayParent === host -> IjkSubtitleOverlayAction.REBIND
    else -> IjkSubtitleOverlayAction.REPLACE
}

internal enum class IjkSubtitleOverlayAction { CREATE, REBIND, REPLACE }

internal fun externalAudioUnsupportedMessage(
    backend: PlaybackRenderBackend,
    hasExternalAudio: Boolean,
    isWebDav: Boolean = false,
): String? {
    if (!hasExternalAudio) return null
    return when {
        backend == PlaybackRenderBackend.EXPERIMENTAL_IJKPLAYER ->
            "IJKPlayer 不支持加载外挂音轨"
        backend == PlaybackRenderBackend.EXPERIMENTAL_MPV_ANDROID ->
            "外部 mpv-android 不支持通过 Intent 加载外挂音轨"
        backend == PlaybackRenderBackend.EXPERIMENTAL_MPV_EMBEDDED && isWebDav ->
            "嵌入式 mpv 当前不支持为 WebDAV 视频加载外挂音轨"
        else -> null
    }
}

internal data class EmbeddedMpvStartupState(
    val isPlaying: Boolean,
    val playbackState: PlaybackState,
)

internal fun resolveEmbeddedMpvStartupState(
    source: PlaybackSource,
    snapshot: MiruMpvSurfaceView.StateSnapshot,
    wasPlaying: Boolean,
): EmbeddedMpvStartupState {
    if (snapshot.eofReached) {
        return EmbeddedMpvStartupState(
            isPlaying = false,
            playbackState = PlaybackState.Ended(source),
        )
    }
    if (snapshot.paused) {
        return EmbeddedMpvStartupState(
            isPlaying = false,
            playbackState = PlaybackState.Paused(source, snapshot.positionMs),
        )
    }
    val isPlaying = wasPlaying || snapshot.positionMs > 0L
    return EmbeddedMpvStartupState(
        isPlaying = isPlaying,
        playbackState = if (isPlaying) {
            PlaybackState.Playing(source, snapshot.positionMs)
        } else {
            PlaybackState.Buffering(source, snapshot.positionMs)
        },
    )
}

internal fun shouldPublishEmbeddedMpvStateChange(
    current: PlaybackState,
    next: PlaybackState,
): Boolean = when {
    current is PlaybackState.Playing && next is PlaybackState.Playing -> current.source != next.source
    current is PlaybackState.Paused && next is PlaybackState.Paused -> current.source != next.source
    current is PlaybackState.Buffering && next is PlaybackState.Buffering -> current.source != next.source
    else -> current != next
}

internal fun isEmbeddedMpvHostReady(hostView: ViewGroup?): Boolean =
    hostView?.isAttachedToWindow == true && hostView.width > 0 && hostView.height > 0

internal fun shouldLogPlaybackLoad(
    loadEventInfo: LoadEventInfo,
    mediaLoadData: MediaLoadData,
): Boolean {
    val scheme = loadEventInfo.dataSpec.uri.scheme?.lowercase()
    return mediaLoadData.dataType == C.DATA_TYPE_MEDIA &&
        (scheme == "http" || scheme == "https")
}

internal fun subtitleMimeTypeForFormat(format: SubtitleFormat): String = when (format) {
    SubtitleFormat.SRT -> MimeTypes.APPLICATION_SUBRIP
    SubtitleFormat.ASS, SubtitleFormat.SSA -> MimeTypes.TEXT_SSA
    SubtitleFormat.VTT -> MimeTypes.TEXT_VTT
    else -> MimeTypes.APPLICATION_SUBRIP
}

internal fun mediaTrackTypeLabel(trackType: Int): String = when (trackType) {
    C.TRACK_TYPE_VIDEO -> "video"
    C.TRACK_TYPE_AUDIO -> "audio"
    C.TRACK_TYPE_TEXT -> "text"
    C.TRACK_TYPE_DEFAULT -> "default"
    C.TRACK_TYPE_METADATA -> "metadata"
    C.TRACK_TYPE_IMAGE -> "image"
    C.TRACK_TYPE_NONE -> "none"
    C.TRACK_TYPE_UNKNOWN -> "unknown"
    else -> trackType.toString()
}

private const val REMOTE_FAST_FORWARD_MS = 30_000L
private const val REMOTE_REWIND_MS = 10_000L
private const val MAX_PLAYBACK_CLOCK_SAMPLES = 240
private const val IJK_SUBTITLE_CLOCK_INTERVAL_MS = 100L
private const val IJK_STARTUP_TIMEOUT_MS = 20_000L
private const val IJK_STARTUP_ERROR_MESSAGE = "IJK 播放器未能启动：视频 Surface 不可用（请重试或切换播放器后端）"

internal fun submitIjkSubtitleClockFrame(
    session: LibassSubtitleSession,
    positionMs: Long,
    storageWidth: Int,
    storageHeight: Int,
    expectedTickWallNs: Long,
) {
    session.submitVideoFrame(
        presentationTimeUs = positionMs * 1_000L,
        storageWidth = storageWidth,
        storageHeight = storageHeight,
        anchorWallNs = expectedTickWallNs,
        mappingWallNs = null,
    )
}


typealias Tracks = androidx.media3.common.Tracks
