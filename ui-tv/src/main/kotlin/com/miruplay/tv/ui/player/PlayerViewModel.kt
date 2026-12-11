package com.miruplay.tv.ui.player

import android.util.Log
import android.view.View
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.miruplay.tv.core.common.Result
import com.miruplay.tv.core.common.UiText
import com.miruplay.tv.core.common.rawUiText
import com.miruplay.tv.core.common.uiText
import com.miruplay.tv.mediasource.MediaSourceFactory
import com.miruplay.tv.model.Episode
import com.miruplay.tv.model.EpisodeVersion
import com.miruplay.tv.model.EpisodeVersionSelectionPolicy
import com.miruplay.tv.model.FormatAwareToneMappingPreferences
import com.miruplay.tv.model.PlaybackEndAction
import com.miruplay.tv.model.PlaybackRenderBackend
import com.miruplay.tv.model.PLAYBACK_SEEK_BACK_SECONDS
import com.miruplay.tv.model.PLAYBACK_SEEK_FORWARD_SECONDS
import com.miruplay.tv.model.PlaybackProgressSession
import com.miruplay.tv.model.PlaybackSource
import com.miruplay.tv.model.PlaybackState
import com.miruplay.tv.model.PlaybackTimingConventions
import com.miruplay.tv.model.ToneMappingProfilePreset
import com.miruplay.tv.model.ToneMappingRuleSet
import com.miruplay.tv.model.VideoRenderRuleKey
import com.miruplay.tv.model.VideoSignalDescriptor
import com.miruplay.tv.model.adjustForSession
import com.miruplay.tv.model.availableVersions
import com.miruplay.tv.model.buildToneMappingPreset
import com.miruplay.tv.model.displayTitle
import com.miruplay.tv.model.playbackDisplayTitle
import com.miruplay.tv.model.toApproximatePreset
import com.miruplay.tv.player.AudioTrack
import com.miruplay.tv.player.LibVlcVoutMode
import com.miruplay.tv.player.LibassSubtitleMonitorSnapshot
import com.miruplay.tv.player.LibassSubtitleSession
import com.miruplay.tv.player.PlaybackController
import com.miruplay.tv.player.PlaybackHealthSnapshot
import com.miruplay.tv.model.SubtitleTrack
import com.miruplay.tv.model.toPlaybackSource
import com.miruplay.tv.repository.BangumiEpisodeComment
import com.miruplay.tv.repository.BangumiEpisodeCommentsService
import com.miruplay.tv.repository.MediaIndexRepository
import com.miruplay.tv.repository.MediaSourceRepository
import com.miruplay.tv.repository.MetadataRepository
import com.miruplay.tv.repository.NextPlaybackSourceResolver
import com.miruplay.tv.repository.PlaybackSidecarResolver
import com.miruplay.tv.repository.PlaybackPreferencesRepository
import com.miruplay.tv.repository.PlaybackProgressRepository
import com.miruplay.tv.repository.ScanPreferencesRepository
import com.miruplay.tv.repository.savePlaybackProgressOnCompletion
import com.miruplay.tv.repository.savePlaybackProgressSnapshot
import com.miruplay.tv.sync.BangumiSyncEngine
import com.miruplay.tv.translation.SubtitleTranslationService
import com.miruplay.tv.translation.TranslationPreferencesRepository
import com.miruplay.tv.translation.TranslationProvider
import androidx.media3.common.Player
import dagger.Lazy
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val playbackController: PlaybackController,
    private val progressRepository: PlaybackProgressRepository,
    private val metadataRepository: Lazy<MetadataRepository>,
    private val mediaRepository: Lazy<MediaSourceRepository>,
    private val mediaSourceFactory: Lazy<MediaSourceFactory>,
    private val mediaIndexRepository: Lazy<MediaIndexRepository>,
    private val bangumiSyncEngine: Lazy<BangumiSyncEngine>,
    private val bangumiEpisodeCommentsService: Lazy<BangumiEpisodeCommentsService>,
    private val playbackPreferences: PlaybackPreferencesRepository,
    private val scanPreferences: ScanPreferencesRepository,
    private val subtitleTranslationService: SubtitleTranslationService,
    private val translationPreferences: TranslationPreferencesRepository,
) : ViewModel() {
    val playbackState: StateFlow<PlaybackState> = playbackController.state
    val currentVideoSignalDescriptor: StateFlow<VideoSignalDescriptor?> = playbackController.currentVideoSignalDescriptor
    val currentRenderRuleKey: StateFlow<VideoRenderRuleKey> = playbackController.currentRenderRuleKey
    val currentToneMappingRuleSet: StateFlow<ToneMappingRuleSet> = playbackController.currentToneMappingRuleSet
    val currentRequestedBackend: StateFlow<PlaybackRenderBackend> = playbackController.requestedRenderBackend
    val currentActiveBackend: StateFlow<PlaybackRenderBackend> = playbackController.activeRenderBackend
    val fallbackReason: StateFlow<String?> = playbackController.fallbackReason
    val sessionRuleOverrides: StateFlow<Map<VideoRenderRuleKey, ToneMappingRuleSet>> = playbackController.sessionRuleOverrides

    private val _currentPosition = MutableStateFlow(0L)
    val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _availableSubtitles = MutableStateFlow<List<SubtitleTrack>>(emptyList())
    val availableSubtitles: StateFlow<List<SubtitleTrack>> = _availableSubtitles.asStateFlow()

    private val _availableAudioTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val availableAudioTracks: StateFlow<List<AudioTrack>> = _availableAudioTracks.asStateFlow()

    private val _selectedSubtitleTrackIndex = MutableStateFlow<Int?>(null)
    val selectedSubtitleTrackIndex: StateFlow<Int?> = _selectedSubtitleTrackIndex.asStateFlow()

    private val _selectedAudioTrackIndex = MutableStateFlow<Int?>(null)
    val selectedAudioTrackIndex: StateFlow<Int?> = _selectedAudioTrackIndex.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _controlsVisible = MutableStateFlow(true)
    val controlsVisible: StateFlow<Boolean> = _controlsVisible.asStateFlow()

    private val _controlsInteractionToken = MutableStateFlow(0)
    val controlsInteractionToken: StateFlow<Int> = _controlsInteractionToken.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _activePlaybackSource = MutableStateFlow<PlaybackSource?>(null)
    val activePlaybackSource: StateFlow<PlaybackSource?> = _activePlaybackSource.asStateFlow()

    private val _displayTitle = MutableStateFlow<UiText>(rawUiText(""))
    val displayTitle: StateFlow<UiText> = _displayTitle.asStateFlow()

    private val _displaySubtitle = MutableStateFlow("")
    val displaySubtitle: StateFlow<String> = _displaySubtitle.asStateFlow()

    private val _finishEvents = MutableSharedFlow<PlaybackFinishEvent>(extraBufferCapacity = 1)
    val finishEvents: SharedFlow<PlaybackFinishEvent> = _finishEvents.asSharedFlow()
    private val _formatAwarePreferences = MutableStateFlow(FormatAwareToneMappingPreferences())
    val formatAwarePreferences: StateFlow<FormatAwareToneMappingPreferences> = _formatAwarePreferences.asStateFlow()
    private val _subtitleBackgroundTransparent = MutableStateFlow(false)
    val subtitleBackgroundTransparent: StateFlow<Boolean> = _subtitleBackgroundTransparent.asStateFlow()
    private var allEpisodeComments: List<BangumiEpisodeComment> = emptyList()
    private var episodeCommentsGeneration = 0L
    private val _episodeComments = MutableStateFlow(EpisodeCommentsUiState())
    val episodeComments: StateFlow<EpisodeCommentsUiState> = _episodeComments.asStateFlow()

    private val _subtitleTranslationState =
        MutableStateFlow<SubtitleTranslationState>(SubtitleTranslationState.Idle)
    val subtitleTranslationState: StateFlow<SubtitleTranslationState> =
        _subtitleTranslationState.asStateFlow()

    init {
        viewModelScope.launch {
            refreshFormatAwarePreferences()
            _subtitleBackgroundTransparent.value = playbackPreferences.getSubtitleBackgroundTransparent()
        }
        viewModelScope.launch {
            playbackState.collect { state ->
                _errorMessage.value = (state as? PlaybackState.Error)?.error
            }
        }
    }

    /** Expose Media3 Player for PlayerView rendering */
    fun getPlayer(): Player? = playbackController.getPlayer()

    fun getLibassSubtitleSession(): LibassSubtitleSession? =
        playbackController.getLibassSubtitleSession()

    fun currentPlaybackHealthSnapshot(): PlaybackHealthSnapshot? =
        playbackController.currentPlaybackHealthSnapshot()

    fun currentLibassMonitorSnapshot(): LibassSubtitleMonitorSnapshot? =
        playbackController.currentLibassSubtitleMonitorSnapshot()

    fun usesVlcVideoLayout(): Boolean = playbackController.usesVlcVideoLayout()

    fun needsVlcVideoHostBinding(): Boolean = playbackController.needsVlcVideoHostBinding()

    fun bindVlcVideoHost(hostView: View) {
        Log.i(
            "PlayerViewModel",
            "bindVlcVideoHost host=${hostView.javaClass.simpleName} controller=${playbackController.javaClass.simpleName}",
        )
        playbackController.bindVlcVideoHost(hostView)
    }

    fun unbindVlcVideoHost(ownerToken: Any) {
        if (!ownsActivePlayback(ownerToken)) {
            return
        }
        Log.i(
            "PlayerViewModel",
            "unbindVlcVideoHost controller=${playbackController.javaClass.simpleName}",
        )
        playbackController.unbindVlcVideoHost()
    }

    private val _pendingNextEpisode = MutableStateFlow<Episode?>(null)
    val pendingNextEpisode: StateFlow<Episode?> = _pendingNextEpisode.asStateFlow()

    private val _canPlayPreviousEpisode = MutableStateFlow(false)
    val canPlayPreviousEpisode: StateFlow<Boolean> = _canPlayPreviousEpisode.asStateFlow()

    private val _canPlayNextEpisode = MutableStateFlow(false)
    val canPlayNextEpisode: StateFlow<Boolean> = _canPlayNextEpisode.asStateFlow()

    private var pendingSelectionExitsPlayback = false

    private var progressSaveJob: Job? = null
    private var positionPollJob: Job? = null
    private var finishObserverJob: Job? = null
    private var presentationJob: Job? = null
    private var activeSource: PlaybackSource? = null
    private var activeScreenOwnerToken: Any? = null
    private var pendingSeekPositionMs: Long? = null
    private val nextPlaybackSourceResolver by lazy {
        NextPlaybackSourceResolver(
            metadata = metadataRepository.get(),
            progress = progressRepository,
            mediaSources = mediaRepository.get(),
            index = mediaIndexRepository.get(),
            mergeSameAnimeEnabled = { scanPreferences.getPreferences().mergeSameAnimeEnabled },
        )
    }
    private val playbackSidecarResolver by lazy {
        PlaybackSidecarResolver(
            index = mediaIndexRepository.get(),
            mediaSources = mediaRepository.get(),
            listSiblingPaths = { mediaSourceInfo, videoPath ->
                listPlaybackSiblingPaths(mediaSourceFactory.get(), mediaSourceInfo, videoPath)
            },
        )
    }

    fun play(source: PlaybackSource, ownerToken: Any? = activeScreenOwnerToken) {
        viewModelScope.launch {
            val resolvedSource = playbackSidecarResolver.resolve(source)
            _errorMessage.value = null
            pendingSeekPositionMs = null
            _currentPosition.value = resolvedSource.startPosition.coerceAtLeast(0L)
            activeSource = resolvedSource
            activeScreenOwnerToken = ownerToken
            episodeCommentsGeneration += 1
            allEpisodeComments = emptyList()
            _episodeComments.value = EpisodeCommentsUiState()
            _pendingNextEpisode.value = null
            pendingSelectionExitsPlayback = false
            _activePlaybackSource.value = resolvedSource
            refreshAdjacentEpisodeAvailability(resolvedSource)
            startPresentationResolution(resolvedSource)
            refreshFormatAwarePreferences()
            playbackController.play(resolvedSource).also {
                _duration.value = playbackController.getDuration()
                refreshTracks()
                startPositionPolling()
                startProgressSaving(resolvedSource)
                startFinishObserver(resolvedSource)
            }
        }
    }

    fun loadEpisodeComments(loadMore: Boolean = false) {
        val source = activeSource ?: return
        val generation = episodeCommentsGeneration
        val current = _episodeComments.value
        if (current.isLoading) return
        if (loadMore && allEpisodeComments.isNotEmpty()) {
            val visibleCount = (current.comments.size + COMMENTS_PAGE_SIZE).coerceAtMost(allEpisodeComments.size)
            _episodeComments.value = current.copy(
                comments = allEpisodeComments.take(visibleCount),
                hasMore = visibleCount < allEpisodeComments.size,
                errorMessage = null,
            )
            return
        }
        viewModelScope.launch {
            val bangumiEpisodeId = resolveBangumiEpisodeId(source) { episodeId ->
                metadataRepository.get().getCachedEpisode(episodeId).getOrNull()
            }
            if (activeSource != source || episodeCommentsGeneration != generation) return@launch
            if (bangumiEpisodeId == null) {
                _episodeComments.value = EpisodeCommentsUiState(
                    errorMessage = uiText("comments_no_episode", "当前剧集没有匹配到 Bangumi 单集，无法加载评论。"),
                )
                return@launch
            }
            _episodeComments.value = current.copy(isLoading = true, errorMessage = null)
            val (loadedEpisodeId, result) = loadBangumiEpisodeComments(bangumiEpisodeId) { episodeId ->
                bangumiEpisodeCommentsService.get().getEpisodeComments(episodeId)
            }
            when (result) {
                is Result.Success -> {
                    if (activeSource != source || episodeCommentsGeneration != generation) return@launch
                    allEpisodeComments = result.data
                    val visibleComments = result.data.take(COMMENTS_PAGE_SIZE)
                    _episodeComments.value = EpisodeCommentsUiState(
                        episodeId = loadedEpisodeId,
                        comments = visibleComments,
                        hasMore = visibleComments.size < result.data.size,
                    )
                }
                is Result.Error -> {
                    if (activeSource != source || episodeCommentsGeneration != generation) return@launch
                    _episodeComments.value = current.copy(
                        isLoading = false,
                        errorMessage = result.error.toUiText(),
                    )
                }
            }
        }
    }
    fun retry() {
        activeSource?.let { source ->
            play(source.copy(startPosition = _currentPosition.value), activeScreenOwnerToken)
        }
    }

    fun pause() {
        viewModelScope.launch {
            playbackController.pause()
            saveCurrentProgress()
        }
    }

    fun resume() {
        viewModelScope.launch {
            playbackController.resume()
        }
    }

    fun togglePlayback() {
        viewModelScope.launch {
            if (playbackController.isPlaying()) {
                playbackController.pause()
                saveCurrentProgress()
            } else {
                playbackController.resume()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        seekFromControls(positionMs)
    }

    fun skipForward() {
        seekFromControls(seekBasePosition() + PLAYBACK_SEEK_FORWARD_SECONDS * 1_000L)
    }

    fun skipBackward() {
        seekFromControls(seekBasePosition() - PLAYBACK_SEEK_BACK_SECONDS * 1_000L)
    }

    fun playPreviousEpisode() {
        viewModelScope.launch {
            val source = activeSource ?: return@launch
            val episode = nextPlaybackSourceResolver.previousEpisode(source) ?: return@launch
            if (shouldChooseEpisodeVersion(episode)) {
                pendingSelectionExitsPlayback = false
                _pendingNextEpisode.value = episode
            } else {
                nextPlaybackSourceResolver.buildPrevious(source)?.let { play(it) }
            }
        }
    }

    fun playNextEpisode() {
        viewModelScope.launch {
            val source = activeSource ?: return@launch
            val episode = nextPlaybackSourceResolver.nextEpisode(source) ?: return@launch
            if (shouldChooseEpisodeVersion(episode)) {
                pendingSelectionExitsPlayback = false
                _pendingNextEpisode.value = episode
            } else {
                nextPlaybackSourceResolver.build(source)?.let { play(it) }
            }
        }
    }

    private suspend fun shouldChooseEpisodeVersion(episode: Episode): Boolean =
        episode.availableVersions().size > 1 &&
            playbackPreferences.getEpisodeVersionSelectionPolicy() == EpisodeVersionSelectionPolicy.MANUAL

    fun toggleControls() {
        if (_controlsVisible.value) {
            hideControls()
        } else {
            showControls()
        }
    }

    fun showControls() {
        val wasHidden = !_controlsVisible.value
        _controlsVisible.value = true
        _controlsInteractionToken.value += 1
        if (wasHidden) refreshTracks()
    }

    fun hideControls() {
        _controlsVisible.value = false
    }

    fun selectSubtitle(index: Int?) {
        viewModelScope.launch {
            playbackController.setSubtitleTrack(index)
            refreshTracks()
        }
    }

    fun translateSelectedSubtitle(provider: TranslationProvider, targetLanguageCode: String) {
        val source = activeSource ?: run {
            _subtitleTranslationState.value =
                SubtitleTranslationState.Error(uiText("translate_no_content", "当前没有正在播放的内容，无法翻译字幕"))
            return
        }
        val selectedIndex = _selectedSubtitleTrackIndex.value
        val selectedTrack = selectedIndex?.let { index -> _availableSubtitles.value.getOrNull(index) }
        if (selectedTrack == null) {
            _subtitleTranslationState.value = SubtitleTranslationState.Error(
                uiText("translate_no_track", "请先在字幕菜单中选择要翻译的字幕轨道"),
            )
            return
        }
        if (provider == TranslationProvider.DEEPSEEK && translationPreferences.deepSeekApiKey.isBlank()) {
            _subtitleTranslationState.value = SubtitleTranslationState.Error(
                uiText("translate_no_deepseek_key", "未配置 DeepSeek API Key，请在 WebControl 设置中配置后重试"),
            )
            return
        }
        translationPreferences.defaultTargetLanguage = targetLanguageCode
        viewModelScope.launch {
            _subtitleTranslationState.value = SubtitleTranslationState.Translating
            when (
                val result = subtitleTranslationService.translateTrack(
                    track = selectedTrack,
                    targetLanguageCode = targetLanguageCode,
                    provider = provider,
                )
            ) {
                is Result.Success -> {
                    if (activeSource !== source) {
                        // 播放已切换/停止，丢弃翻译结果，避免重新拉起播放。
                        _subtitleTranslationState.value = SubtitleTranslationState.Idle
                        return@launch
                    }
                    val updatedSource = source.copy(
                        subtitleTracks = source.subtitleTracks + result.data,
                        startPosition = _currentPosition.value,
                    )
                    replaySourceWithSubtitleTracks(updatedSource)
                    _subtitleTranslationState.value = SubtitleTranslationState.Idle
                }
                is Result.Error -> {
                    val baseMessage = result.error.toUiText()
                    _subtitleTranslationState.value = SubtitleTranslationState.Error(
                        if (provider == TranslationProvider.DEEPSEEK) {
                            UiText(
                                "translate_deepseek_hint",
                                listOf(baseMessage),
                                "${baseMessage.fallback}（可在 WebControl 设置 DeepSeek API Key）",
                            )
                        } else {
                            baseMessage
                        },
                    )
                }
            }
        }
    }

    fun isDeepSeekKeyConfigured(): Boolean =
        translationPreferences.deepSeekApiKey.isNotBlank()

    fun defaultTranslationTargetLanguage(): String =
        translationPreferences.defaultTargetLanguage

    /**
     * 把追加了翻译字幕轨的 PlaybackSource 重放一次（沿用 retry() 的重入模式），
     * 用当前播放位置作为起点，并在新轨道就绪后自动选中翻译字幕轨。
     */
    private suspend fun replaySourceWithSubtitleTracks(updatedSource: PlaybackSource) {
        val expectedTrackCount = _availableSubtitles.value.size + 1
        _errorMessage.value = null
        pendingSeekPositionMs = null
        _currentPosition.value = updatedSource.startPosition.coerceAtLeast(0L)
        activeSource = updatedSource
        _activePlaybackSource.value = updatedSource
        playbackController.play(updatedSource).also {
            _duration.value = playbackController.getDuration()
            refreshTracks()
            startPositionPolling()
            startProgressSaving(updatedSource)
            startFinishObserver(updatedSource)
        }
        // onTracksChanged 异步派发，轮询等待新 MediaItem 的轨道枚举包含翻译轨（最后一条）。
        var translatedIndex: Int? = null
        for (attempt in 0 until 50) {
            val tracks = playbackController.getAvailableSubtitles()
            if (tracks.size >= expectedTrackCount) {
                translatedIndex = tracks.lastIndex
                break
            }
            delay(100)
        }
        if (translatedIndex != null && translatedIndex >= 0) {
            playbackController.setSubtitleTrack(translatedIndex)
            refreshTracks()
        }
    }

    fun selectAudioTrack(index: Int) {
        viewModelScope.launch {
            playbackController.setAudioTrack(index)
            refreshTracks()
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        viewModelScope.launch {
            playbackController.setPlaybackSpeed(speed)
            _playbackSpeed.value = speed
        }
    }

    fun setToneMappingBackendForSession(backend: PlaybackRenderBackend?) {
        viewModelScope.launch {
            playbackController.setRequestedRenderBackend(backend)
        }
    }

    fun applyToneMappingPresetForCurrentFormat(preset: ToneMappingProfilePreset) {
        viewModelScope.launch {
            val ruleKey = currentRenderRuleKey.value
            playbackController.setSessionRuleOverride(
                ruleKey = ruleKey,
                ruleSet = buildToneMappingPreset(ruleKey, preset),
            )
        }
    }

    fun clearToneMappingSessionOverride() {
        viewModelScope.launch {
            playbackController.clearSessionRuleOverrides()
        }
    }

    fun saveCurrentToneMappingRuleAsDefault() {
        viewModelScope.launch {
            val ruleKey = currentRenderRuleKey.value
            val updated = _formatAwarePreferences.value.normalized().copy(
                rules = _formatAwarePreferences.value.normalized().rules + (
                    ruleKey to currentToneMappingRuleSet.value
                )
            )
            playbackPreferences.setFormatAwareToneMappingPreferences(updated)
            _formatAwarePreferences.value = updated.normalized()
        }
    }

    fun adjustCurrentToneMappingTargetSdrNits(delta: Int) {
        adjustCurrentToneMappingRule { it.adjustForSession(targetSdrNitsDelta = delta) }
    }

    fun adjustCurrentToneMappingContrastRecovery(delta: Int) {
        adjustCurrentToneMappingRule { it.adjustForSession(contrastRecoveryDelta = delta) }
    }

    fun adjustCurrentToneMappingSaturationRecovery(delta: Int) {
        adjustCurrentToneMappingRule { it.adjustForSession(saturationRecoveryDelta = delta) }
    }

    fun adjustCurrentToneMappingHighlightCompression(delta: Int) {
        adjustCurrentToneMappingRule { it.adjustForSession(highlightCompressionDelta = delta) }
    }

    fun resetCurrentToneMappingToDefault() {
        viewModelScope.launch {
            val ruleKey = currentRenderRuleKey.value
            playbackController.setSessionRuleOverride(
                ruleKey = ruleKey,
                ruleSet = _formatAwarePreferences.value.normalized().rules.getValue(ruleKey),
            )
        }
    }

    fun setDefaultToneMappingPreset(ruleKey: VideoRenderRuleKey, preset: ToneMappingProfilePreset) {
        viewModelScope.launch {
            val updated = _formatAwarePreferences.value.normalized().copy(
                rules = _formatAwarePreferences.value.normalized().rules + (
                    ruleKey to buildToneMappingPreset(ruleKey, preset)
                )
            )
            playbackPreferences.setFormatAwareToneMappingPreferences(updated)
            _formatAwarePreferences.value = updated.normalized()
        }
    }

    fun setDefaultRenderBackend(backend: PlaybackRenderBackend) {
        viewModelScope.launch {
            val updated = _formatAwarePreferences.value.normalized().copy(
                defaultBackend = backend
            )
            playbackPreferences.setFormatAwareToneMappingPreferences(updated)
            _formatAwarePreferences.value = updated.normalized()
        }
    }

    fun currentToneMappingPreset(): ToneMappingProfilePreset =
        currentToneMappingRuleSet.value.toApproximatePreset()

    private fun adjustCurrentToneMappingRule(
        transform: (ToneMappingRuleSet) -> ToneMappingRuleSet,
    ) {
        viewModelScope.launch {
            val ruleKey = currentRenderRuleKey.value
            playbackController.setSessionRuleOverride(
                ruleKey = ruleKey,
                ruleSet = transform(currentToneMappingRuleSet.value),
            )
        }
    }

    fun pendingGlFrameCaptureLabel(): String? =
        playbackController.pendingGlFrameCaptureLabel()

    fun pendingLibVlcNativeSnapshotLabel(): String? =
        playbackController.pendingLibVlcNativeSnapshotLabel()

    fun requestLibVlcNativeSnapshot(label: String) {
        playbackController.requestLibVlcNativeSnapshot(label)
    }

    fun currentLibVlcVoutMode(): LibVlcVoutMode? =
        playbackController.currentLibVlcVoutMode()

    fun clearPendingGlFrameCaptureLabel(label: String) {
        playbackController.clearPendingGlFrameCaptureLabel(label)
    }

    fun clearPendingLibVlcNativeSnapshotLabel(label: String) {
        playbackController.clearPendingLibVlcNativeSnapshotLabel(label)
    }

    private fun startPositionPolling() {
        positionPollJob?.cancel()
        positionPollJob = viewModelScope.launch {
            var tick = 0
            while (true) {
                pendingSeekPositionMs?.let {
                    _currentPosition.value = it
                } ?: run {
                    _currentPosition.value = playbackController.getCurrentPosition()
                }
                _duration.value = playbackController.getDuration()
                // Track lists rarely change. Rebuilding them on every clock tick
                // kept the player menu recomposing while the remote was moving focus.
                val controlsOpen = _controlsVisible.value
                if (!controlsOpen || tick % TRACK_REFRESH_TICKS == 0) {
                    refreshTracks()
                }
                tick++
                delay(if (controlsOpen) POSITION_POLL_VISIBLE_MS else POSITION_POLL_HIDDEN_MS)
            }
        }
    }

    private fun seekFromControls(positionMs: Long) {
        val target = coerceSeekPosition(positionMs)
        pendingSeekPositionMs = target
        _currentPosition.value = target
        viewModelScope.launch {
            playbackController.seekTo(target)
            if (pendingSeekPositionMs == target) {
                pendingSeekPositionMs = null
            }
        }
    }

    private fun seekBasePosition(): Long =
        pendingSeekPositionMs ?: _currentPosition.value

    private fun coerceSeekPosition(positionMs: Long): Long {
        return PlaybackTimingConventions.coercePlaybackPositionMs(positionMs, _duration.value)
    }

    private fun refreshTracks() {
        _availableSubtitles.value = playbackController.getAvailableSubtitles()
        _availableAudioTracks.value = playbackController.getAvailableAudioTracks()
        _selectedSubtitleTrackIndex.value = playbackController.getSelectedSubtitleTrackIndex()
        _selectedAudioTrackIndex.value = playbackController.getSelectedAudioTrackIndex()
    }

    private fun startProgressSaving(source: PlaybackSource) {
        progressSaveJob?.cancel()
        progressSaveJob = viewModelScope.launch {
            while (true) {
                delay(15_000) // Every 15 seconds
                saveProgressSnapshot(source)
            }
        }
    }

    private fun startFinishObserver(source: PlaybackSource) {
        finishObserverJob?.cancel()
        finishObserverJob = viewModelScope.launch {
            playbackState
                .filterIsInstance<PlaybackState.Ended>()
                .first { it.source == source }
            handlePlaybackEnded(source)
        }
    }

    fun saveCurrentProgress() {
        viewModelScope.launch {
            saveProgressSnapshot(activeSource)
        }
    }

    fun saveCurrentProgressAndNavigate(ownerToken: Any, onSaved: () -> Unit) {
        viewModelScope.launch {
            if (ownsActivePlayback(ownerToken)) {
                saveProgressSnapshot(activeSource)
                stopPlayback()
            }
            onSaved()
        }
    }

    fun stopPlaybackWhenLeaving(ownerToken: Any) {
        viewModelScope.launch {
            if (!ownsActivePlayback(ownerToken)) {
                return@launch
            }
            saveProgressSnapshot(activeSource)
            stopPlayback()
        }
    }

    private suspend fun saveProgressSnapshot(
        source: PlaybackSource? = activeSource,
        positionMs: Long? = null,
        incrementPlayCount: Boolean = false
    ) {
        val currentSource = source ?: return
        val progressId = currentSource.progressId
            ?: currentSource.episodeId
            ?: extractEpisodeId(currentSource.uri)
        val position = positionMs ?: playbackController.getCurrentPosition()
        savePlaybackProgressSnapshot(
            episodeId = progressId,
            positionMs = position,
            incrementPlayCount = incrementPlayCount,
            saveProgress = progressRepository::saveProgress,
        )
    }

    private suspend fun handlePlaybackEnded(source: PlaybackSource) {
        val episodeId = source.episodeId ?: extractEpisodeId(source.uri)
        val progressId = source.progressId ?: episodeId
        savePlaybackProgressOnCompletion(
            session = PlaybackProgressSession(
                episodeId = progressId,
                startPositionMs = source.startPosition,
            ),
            queryDurationMs = { Result.success(playbackController.getDuration()) },
            queryPositionMs = { Result.success(playbackController.getCurrentPosition()) },
            saveProgress = progressRepository::saveProgress,
        )

        if (playbackPreferences.getEndAction() == PlaybackEndAction.PLAY_NEXT_EPISODE) {
            val nextEpisode = nextPlaybackSourceResolver.nextEpisode(source)
            if (nextEpisode != null && shouldChooseEpisodeVersion(nextEpisode)) {
                bangumiSyncEngine.get().markEpisodeWatched(episodeId)
                pendingSelectionExitsPlayback = true
                _pendingNextEpisode.value = nextEpisode
                return
            }
            val nextSource = buildNextPlaybackSource(source)
            if (nextSource != null) {
                play(nextSource)
                viewModelScope.launch {
                    bangumiSyncEngine.get().markEpisodeWatched(episodeId)
                }
                return
            }
        }

        bangumiSyncEngine.get().markEpisodeWatched(episodeId)
        _finishEvents.emit(PlaybackFinishEvent.NavigateBack)
    }

    fun playNextVersion(version: EpisodeVersion) {
        val episode = _pendingNextEpisode.value ?: return
        viewModelScope.launch {
            play(nextPlaybackSourceResolver.build(episode, version))
        }
    }

    fun cancelNextVersionSelection() {
        _pendingNextEpisode.value = null
        if (pendingSelectionExitsPlayback) {
            pendingSelectionExitsPlayback = false
            _finishEvents.tryEmit(PlaybackFinishEvent.NavigateBack)
        }
    }

    private fun refreshAdjacentEpisodeAvailability(source: PlaybackSource) {
        _canPlayPreviousEpisode.value = false
        _canPlayNextEpisode.value = false
        viewModelScope.launch {
            val previous = nextPlaybackSourceResolver.previousEpisode(source) != null
            val next = nextPlaybackSourceResolver.nextEpisode(source) != null
            if (activeSource == source) {
                _canPlayPreviousEpisode.value = previous
                _canPlayNextEpisode.value = next
            }
        }
    }

    private suspend fun buildNextPlaybackSource(source: PlaybackSource): PlaybackSource? {
        return nextPlaybackSourceResolver.build(source)
    }

    private fun startPresentationResolution(source: PlaybackSource) {
        presentationJob?.cancel()
        _displayTitle.value = rawUiText(source.displayTitle())
        _displaySubtitle.value = source.mediaSourceId
        presentationJob = viewModelScope.launch {
            val episodeId = source.episodeId ?: return@launch
            val metadata = metadataRepository.get()
            val episode = metadata.getCachedEpisode(episodeId).getOrNull() ?: return@launch
            if (activeSource != source) return@launch

            _displayTitle.value = episode.playbackDisplayTitle()
            _displaySubtitle.value = metadata.getCachedMetadata(episode.animeId)
                .getOrNull()
                ?.displayTitle()
                ?.takeIf { it.isNotBlank() }
                ?: source.mediaSourceId.ifBlank { episode.animeId }
        }
    }

    private suspend fun refreshFormatAwarePreferences() {
        _formatAwarePreferences.value = playbackPreferences
            .getFormatAwareToneMappingPreferences()
            .normalized()
    }

    private fun extractEpisodeId(uri: String): String {
        return uri.substringAfterLast("/").substringBeforeLast(".")
    }

    private fun ownsActivePlayback(ownerToken: Any): Boolean =
        shouldOwnerStopPlayback(activeScreenOwnerToken, ownerToken)

    private suspend fun stopPlayback() {
        positionPollJob?.cancel()
        progressSaveJob?.cancel()
        finishObserverJob?.cancel()
        presentationJob?.cancel()
        pendingSeekPositionMs = null
        playbackController.stop()
        activeSource = null
        activeScreenOwnerToken = null
        _activePlaybackSource.value = null
        _pendingNextEpisode.value = null
        pendingSelectionExitsPlayback = false
        _canPlayPreviousEpisode.value = false
        _canPlayNextEpisode.value = false
        _displayTitle.value = rawUiText("")
        _displaySubtitle.value = ""
        allEpisodeComments = emptyList()
        episodeCommentsGeneration += 1
        _episodeComments.value = EpisodeCommentsUiState()
        _currentPosition.value = 0L
        _duration.value = 0L
        _availableSubtitles.value = emptyList()
        _availableAudioTracks.value = emptyList()
        _selectedSubtitleTrackIndex.value = null
        _selectedAudioTrackIndex.value = null
    }

    override fun onCleared() {
        positionPollJob?.cancel()
        progressSaveJob?.cancel()
        finishObserverJob?.cancel()
        presentationJob?.cancel()
        val controller = playbackController
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            controller.stop()
        }
        super.onCleared()
    }

    companion object {
        private const val COMMENTS_PAGE_SIZE = 50
        private const val POSITION_POLL_VISIBLE_MS = 500L
        private const val POSITION_POLL_HIDDEN_MS = 5_000L
        private const val TRACK_REFRESH_TICKS = 4
    }
}

data class EpisodeCommentsUiState(
    val episodeId: Int? = null,
    val comments: List<BangumiEpisodeComment> = emptyList(),
    val isLoading: Boolean = false,
    val hasMore: Boolean = false,
    val errorMessage: UiText? = null,
)

internal suspend fun resolveBangumiEpisodeId(
    source: PlaybackSource,
    loadCachedEpisode: suspend (String) -> Episode?,
): Int? = source.bangumiEpisodeId
    ?: source.episodeId?.let { loadCachedEpisode(it)?.bangumiEpisodeId }

internal suspend fun loadBangumiEpisodeComments(
    episodeId: Int,
    loadComments: suspend (Int) -> Result<List<BangumiEpisodeComment>>,
): Pair<Int, Result<List<BangumiEpisodeComment>>> = episodeId to loadComments(episodeId)

internal fun shouldOwnerStopPlayback(activeOwnerToken: Any?, candidateOwnerToken: Any): Boolean =
    activeOwnerToken === candidateOwnerToken

sealed interface PlaybackFinishEvent {
    data object NavigateBack : PlaybackFinishEvent
}

sealed interface SubtitleTranslationState {
    data object Idle : SubtitleTranslationState
    data object Translating : SubtitleTranslationState
    data class Error(val message: UiText) : SubtitleTranslationState
}
