package com.miruplay.tv.ui.mode

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.miruplay.tv.model.Anime
import com.miruplay.tv.model.ProgressRecord
import com.miruplay.tv.model.dramaFeatureSubtitle
import com.miruplay.tv.model.dramaPosterSubtitle
import com.miruplay.tv.model.displayTitle
import com.miruplay.tv.core.common.UiMessage
import com.miruplay.tv.core.common.UiText
import com.miruplay.tv.model.libraryHasSourcesEmptyMessage
import com.miruplay.tv.ui.common.resolve
import com.miruplay.tv.model.libraryCancelScanActionLabel
import com.miruplay.tv.model.libraryCollectedCountLabel
import com.miruplay.tv.model.libraryContinueWatchingSubtitle
import com.miruplay.tv.model.libraryContinueWatchingSectionTitle
import com.miruplay.tv.model.libraryFeaturedSectionTitle
import com.miruplay.tv.model.libraryFilesScannedLabel
import com.miruplay.tv.model.libraryManualScanActionLabel
import com.miruplay.tv.model.libraryNoSourcesMessage
import com.miruplay.tv.model.libraryPosterWallSectionTitle
import com.miruplay.tv.model.libraryRecentlyAddedSectionTitle
import com.miruplay.tv.model.libraryScanActionLabel
import com.miruplay.tv.model.libraryScanNowActionLabel
import com.miruplay.tv.model.libraryScanningTitle
import com.miruplay.tv.model.librarySettingsActionLabel
import com.miruplay.tv.model.playbackProgressRecordLabel
import com.miruplay.tv.scanner.LibraryScanState
import com.miruplay.tv.ui.components.AnimePosterCard
import com.miruplay.tv.ui.components.FeatureAnimeCard
import com.miruplay.tv.ui.components.LoadingIndicator
import com.miruplay.tv.ui.components.OverscanContainer
import com.miruplay.tv.ui.components.TvButton
import com.miruplay.tv.ui.components.rememberInitialFocusHandle
import com.miruplay.tv.ui.drama.DramaBackdropArtworkPlaceholder
import com.miruplay.tv.ui.drama.DramaPosterArtworkPlaceholder
import com.miruplay.tv.ui.drama.dramaEpisodeProgressIndicatorFraction
import com.miruplay.tv.ui.theme.AnimeRed
import com.miruplay.tv.ui.theme.DarkSurface
import com.miruplay.tv.ui.theme.TextPrimary
import com.miruplay.tv.ui.theme.TextSecondary
import com.miruplay.tv.ui.theme.TvTypography
import com.miruplay.tv.ui.theme.WarningYellow

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun DramaLibraryScreen(
    onNavigateToSettings: () -> Unit,
    onNavigateToDetail: (String) -> Unit,
    viewModel: DramaLibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refresh(showLoading = false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    OverscanContainer {
        Column(modifier = Modifier.fillMaxSize()) {
            DramaLibraryScreenHeader(
                viewModel = viewModel,
                onNavigateToSettings = onNavigateToSettings,
            )

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val uiState = state) {
                DramaLibraryUiState.Loading -> LoadingIndicator()
                DramaLibraryUiState.NoSources -> {
                    DramaEmptyState(
                        message = libraryNoSourcesMessage().resolve(),
                        buttonText = com.miruplay.tv.model.libraryAddSourceActionLabel().resolve(),
                        onClick = onNavigateToSettings,
                    )
                }
                DramaLibraryUiState.HasSources -> {
                    DramaEmptyState(
                        message = libraryHasSourcesEmptyMessage().resolve(),
                        buttonText = libraryScanNowActionLabel().resolve(),
                        onClick = viewModel::scanNow,
                    )
                }
                is DramaLibraryUiState.ScanError -> {
                    DramaEmptyState(
                        message = uiState.message.resolve(),
                        buttonText = libraryManualScanActionLabel().resolve(),
                        onClick = viewModel::scanNow,
                    )
                }
                is DramaLibraryUiState.Ready -> {
                    DramaLibraryContent(
                        state = uiState,
                        onNavigateToDetail = onNavigateToDetail,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun DramaLibraryScreenHeader(
    viewModel: DramaLibraryViewModel,
    onNavigateToSettings: () -> Unit,
) {
    val scanState by viewModel.scanState.collectAsStateWithLifecycle()
    DramaLibraryHeader(
        activeScan = scanState as? LibraryScanState.Scanning,
        onScan = viewModel::scanNow,
        onCancelScan = viewModel::cancelScan,
        onNavigateToSettings = onNavigateToSettings,
    )
}

@Composable
private fun DramaLibraryHeader(
    activeScan: LibraryScanState.Scanning?,
    onScan: () -> Unit,
    onCancelScan: () -> Unit,
    onNavigateToSettings: () -> Unit,
) {
    val headerInitialFocus = rememberInitialFocusHandle(
        key = Unit,
        enabled = activeScan == null,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.widthIn(min = 188.dp),
        ) {
            Text(
                text = "电视剧",
                style = TvTypography.title,
                color = TextPrimary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "电视剧媒体库 · 在线元数据",
                style = TvTypography.body,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (activeScan != null) {
            DramaScanProgressBanner(
                state = activeScan,
                onCancel = onCancelScan,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (activeScan == null) {
                TvButton(
                    text = libraryScanActionLabel().resolve(),
                    icon = Icons.Filled.Refresh,
                    onClick = onScan,
                    modifier = Modifier
                        .width(132.dp)
                        .then(headerInitialFocus.modifier()),
                )
            }
            // Keep Settings out of any "initial focus" logic. On TV, reclaiming
            // focus into the top-right actions after the user starts navigating
            // feels like focus theft and breaks D-pad flow.
            TvButton(
                text = librarySettingsActionLabel().resolve(),
                onClick = onNavigateToSettings,
                modifier = Modifier.width(132.dp),
            )
        }
    }
}

@Composable
private fun DramaEmptyState(
    message: String,
    buttonText: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            color = TextSecondary,
            style = TvTypography.subtitle,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        TvButton(text = buttonText, onClick = onClick)
    }
}

@Composable
private fun DramaScanProgressBanner(
    state: LibraryScanState.Scanning,
    modifier: Modifier = Modifier,
    onCancel: () -> Unit,
) {
    val cancelFocus = rememberInitialFocusHandle(
        key = Unit,
        enabled = state.canCancel,
        initialDelayMillis = 50,
    )

    Row(
        modifier = modifier
            .heightIn(min = 64.dp)
            .background(DarkSurface, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .border(1.dp, AnimeRed.copy(alpha = 0.42f), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LoadingIndicator(
            modifier = Modifier.size(34.dp),
            color = AnimeRed,
        )
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = libraryScanningTitle().resolve(),
                color = TextPrimary,
                style = TvTypography.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${libraryFilesScannedLabel(state.filesScanned).resolve()} · ${state.currentPath.ifBlank { "电视剧媒体源" }}",
                color = TextSecondary,
                style = TvTypography.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (state.canCancel) {
            TvButton(
                text = libraryCancelScanActionLabel().resolve(),
                onClick = onCancel,
                modifier = Modifier
                    .width(132.dp)
                    .then(cancelFocus.modifier()),
                secondary = true,
            )
        }
    }
}

private const val DramaPosterColumns = 6

@Composable
private fun DramaLibraryContent(
    state: DramaLibraryUiState.Ready,
    onNavigateToDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val posterRows = androidx.compose.runtime.remember(state.browseSections) {
        state.browseSections.map { section ->
            section.title to section.series.chunked(DramaPosterColumns)
        }
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        val scanNotice = state.scanNotice
        if (scanNotice != null) {
            item(key = "scan-notice") {
                DramaLibraryNoticeBanner(scanNotice)
                Spacer(Modifier.height(18.dp))
            }
        }

        if (state.featuredSeries.isNotEmpty()) {
            item(key = "featured") {
                DramaSectionHeader(
                    title = libraryFeaturedSectionTitle(),
                    trailing = libraryCollectedCountLabel(state.totalSeriesCount).resolve(),
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(end = 24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 30.dp),
                ) {
                    items(state.featuredSeries, key = { it.id }) { series ->
                        FeatureAnimeCard(
                            anime = series.toAnimeProxy(),
                            subtitle = series.dramaFeatureSubtitle(),
                            backdropPlaceholder = { DramaBackdropArtworkPlaceholder(title = series.displayTitle()) },
                            posterPlaceholder = { DramaPosterArtworkPlaceholder(title = series.displayTitle()) },
                            onClick = { onNavigateToDetail(series.id) },
                        )
                    }
                }
            }
        }

        if (state.continueWatching.isNotEmpty()) {
            item(key = "continue") {
                DramaSectionHeader(title = libraryContinueWatchingSectionTitle())
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(end = 24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 30.dp),
                ) {
                    items(state.continueWatching, key = { it.episode.id }) { item ->
                        AnimePosterCard(
                            anime = item.series.toAnimeProxy(),
                            subtitle = dramaContinueWatchingSubtitle(item.episode.episodeNumber, item.progress),
                            progress = dramaEpisodeProgressIndicatorFraction(item.episode, item.progress),
                            imagePlaceholder = { DramaPosterArtworkPlaceholder(title = item.series.displayTitle()) },
                            onClick = { onNavigateToDetail(item.series.id) },
                        )
                    }
                }
            }
        }

        if (state.recentlyAdded.isNotEmpty()) {
            item(key = "recent") {
                DramaSectionHeader(title = libraryRecentlyAddedSectionTitle())
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(end = 24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 30.dp),
                ) {
                    items(state.recentlyAdded, key = { it.id }) { series ->
                        AnimePosterCard(
                            anime = series.toAnimeProxy(),
                            subtitle = series.dramaPosterSubtitle(),
                            imagePlaceholder = { DramaPosterArtworkPlaceholder(title = series.displayTitle()) },
                            onClick = { onNavigateToDetail(series.id) },
                        )
                    }
                }
            }
        }

        item(key = "poster-wall-header") {
            DramaSectionHeader(
                title = libraryPosterWallSectionTitle(),
                trailing = libraryCollectedCountLabel(state.totalSeriesCount).resolve(),
            )
        }
        if (posterRows.isEmpty()) {
            item(key = "poster-wall-fallback") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(end = 24.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(state.series, key = { it.id }) { item ->
                        AnimePosterCard(
                            anime = item.toAnimeProxy(),
                            subtitle = item.dramaPosterSubtitle(),
                            imagePlaceholder = { DramaPosterArtworkPlaceholder(title = item.displayTitle()) },
                            onClick = { onNavigateToDetail(item.id) },
                        )
                    }
                }
            }
        } else {
            for ((sectionIndex, entry) in posterRows.withIndex()) {
                val (browseTitle, rows) = entry
                if (browseTitle != null && browseTitle.fallback.isNotBlank()) {
                    item(key = "poster-section-$sectionIndex") {
                        Text(
                            text = browseTitle.resolve(),
                            style = TvTypography.body,
                            color = TextSecondary,
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                    }
                }
                items(
                    items = rows,
                    key = { row -> "poster-$sectionIndex-${row.first().id}" },
                ) { row ->
                    DramaPosterRow(
                        row = row,
                        onNavigateToDetail = onNavigateToDetail,
                        modifier = Modifier.padding(bottom = 18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DramaPosterRow(
    row: List<com.miruplay.tv.model.DramaSeries>,
    onNavigateToDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        row.forEach { item ->
            AnimePosterCard(
                anime = item.toAnimeProxy(),
                subtitle = item.dramaPosterSubtitle(),
                width = 170.dp,
                height = 254.dp,
                imagePlaceholder = { DramaPosterArtworkPlaceholder(title = item.displayTitle()) },
                onClick = { onNavigateToDetail(item.id) },
            )
        }
        repeat((DramaPosterColumns - row.size).coerceAtLeast(0)) {
            Box(modifier = Modifier.width(170.dp))
        }
    }
}

@Composable
private fun DramaLibraryNoticeBanner(
    message: UiMessage,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                WarningYellow.copy(alpha = 0.12f),
                androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            )
            .border(
                1.dp,
                WarningYellow.copy(alpha = 0.36f),
                androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = message.text.resolve(),
            style = TvTypography.body,
            color = TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DramaSectionHeader(
    title: UiText,
    trailing: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title.resolve(),
            style = TvTypography.subtitle,
            color = TextPrimary,
        )
        if (!trailing.isNullOrBlank()) {
            Text(
                text = trailing,
                style = TvTypography.body,
                color = TextSecondary,
            )
        }
    }
}

private fun com.miruplay.tv.model.DramaSeries.toAnimeProxy() =
    Anime(
        id = id,
        title = displayTitle(),
        summary = summary,
        episodeCount = episodeCount,
        airDate = firstAirDate,
        posterUrl = posterUrl,
        fanartUrl = fanartUrl,
    )

internal fun dramaContinueWatchingSubtitle(
    episodeNumber: Int?,
    progress: ProgressRecord?,
): UiText {
    val baseSubtitle = libraryContinueWatchingSubtitle(episodeNumber)
    val position = progress?.positionMs?.coerceAtLeast(0L) ?: 0L
    if (position <= 0L) return baseSubtitle
    val progressSubtitle = playbackProgressRecordLabel(progress)
    return UiText(
        "drama_continue_subtitle",
        listOf(baseSubtitle, progressSubtitle),
        "${baseSubtitle.fallback} · ${progressSubtitle.fallback}",
    )
}
