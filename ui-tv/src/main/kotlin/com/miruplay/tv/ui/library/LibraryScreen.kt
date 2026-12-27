package com.miruplay.tv.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.ui.res.stringResource
import com.miruplay.tv.ui.tv.R
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import com.miruplay.tv.model.Anime
import com.miruplay.tv.model.Episode
import com.miruplay.tv.model.PosterWallArrangement
import com.miruplay.tv.model.availableVersions
import com.miruplay.tv.model.displayTitle
import com.miruplay.tv.model.libraryAddSourceActionLabel
import com.miruplay.tv.model.libraryCancelScanActionLabel
import com.miruplay.tv.ui.common.resolve
import com.miruplay.tv.model.libraryCollectedCountLabel
import com.miruplay.tv.model.librarySeriesContinueSubtitle
import com.miruplay.tv.model.librarySeriesContinueTitle
import com.miruplay.tv.model.libraryFeaturedSectionTitle
import com.miruplay.tv.model.libraryFilesScannedLabel
import com.miruplay.tv.model.libraryHasSourcesEmptyMessage
import com.miruplay.tv.core.common.UiMessage
import com.miruplay.tv.model.libraryManualScanActionLabel
import com.miruplay.tv.model.libraryNoSourcesMessage
import com.miruplay.tv.model.libraryPosterWallSectionTitle
import com.miruplay.tv.model.libraryRecentlyAddedSectionTitle
import com.miruplay.tv.model.libraryScheduleActionLabel
import com.miruplay.tv.model.libraryScanActionLabel
import com.miruplay.tv.model.libraryScanNowActionLabel
import com.miruplay.tv.model.libraryScanningTitle
import com.miruplay.tv.model.librarySettingsActionLabel
import com.miruplay.tv.model.librarySubtitleLabel
import com.miruplay.tv.model.libraryTitleLabel
import com.miruplay.tv.model.progressFraction
import com.miruplay.tv.model.posterWallSections
import com.miruplay.tv.model.withVersion
import com.miruplay.tv.scanner.LibraryScanState
import com.miruplay.tv.repository.LibraryContinueWatchingAnime
import com.miruplay.tv.ui.components.*
import com.miruplay.tv.ui.theme.*
import kotlinx.coroutines.delay

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun LibraryScreen(
    onNavigateToSettings: () -> Unit,
    onNavigateToSchedule: () -> Unit,
    onNavigateToDetail: (String) -> Unit,
    onPlayEpisode: (Episode) -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel()
) {
    val uiState by viewModel.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    var searchQuery by remember { mutableStateOf("") }
    var searchActive by remember { mutableStateOf(false) }
    var restoreSearchFocus by remember { mutableStateOf(false) }
    var versionChoice by remember { mutableStateOf<Episode?>(null) }
    val headerFocusRequester = remember { FocusRequester() }
    val contentState = uiState as? LibraryUiState.HasContent
    val initialContentFocus = rememberInitialFocusHandle(
        key = contentState?.allAnime?.firstOrNull()?.id,
        enabled = contentState != null,
        initialDelayMillis = 500,
    )

    BackHandler(enabled = searchActive) {
        searchActive = false
        searchQuery = ""
        restoreSearchFocus = true
    }
    BackHandler(enabled = versionChoice != null) {
        versionChoice = null
    }

    val requestPlay: (Episode) -> Unit = { episode ->
        if (episode.availableVersions().size > 1) {
            versionChoice = episode
        } else {
            onPlayEpisode(episode)
        }
    }

    LaunchedEffect(searchActive, restoreSearchFocus) {
        if (!searchActive && restoreSearchFocus) {
            delay(50)
            headerFocusRequester.requestFocus()
            restoreSearchFocus = false
        }
    }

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
            LibraryScreenHeader(
                viewModel = viewModel,
                searchQuery = searchQuery,
                searchActive = searchActive,
                headerFocusRequester = headerFocusRequester,
                contentFocusRequester = initialContentFocus.requester(),
                onSearchQueryChange = { searchQuery = it },
                onSearchActiveChange = { active ->
                    searchActive = active
                    if (!active) {
                        searchQuery = ""
                        restoreSearchFocus = true
                    }
                },
                onNavigateToSettings = onNavigateToSettings,
                onNavigateToSchedule = onNavigateToSchedule,
            )

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val state = uiState) {
                is LibraryUiState.Loading -> {
                    LoadingIndicator()
                }
                
                is LibraryUiState.NoSources -> {
                    EmptyState(
                        message = libraryNoSourcesMessage().resolve(),
                        buttonText = libraryAddSourceActionLabel().resolve(),
                        onClick = onNavigateToSettings
                    )
                }
                
                is LibraryUiState.HasSources -> {
                    EmptyState(
                        message = libraryHasSourcesEmptyMessage().resolve(),
                        buttonText = libraryScanNowActionLabel().resolve(),
                        onClick = { viewModel.scanNow() }
                    )
                }
                is LibraryUiState.ScanError -> {
                    EmptyState(
                        message = state.message.resolve(),
                        buttonText = libraryManualScanActionLabel().resolve(),
                        onClick = { viewModel.scanNow() }
                    )
                }
                
                is LibraryUiState.HasContent -> {
                    LibraryContent(
                        seriesContinueWatching = state.seriesContinueWatching,
                        recentlyAdded = state.recentlyAdded,
                        allAnime = state.allAnime,
                        posterWallArrangement = state.posterWallArrangement,
                        scanNotice = state.scanNotice,
                        searchQuery = searchQuery,
                        initialContentFocus = initialContentFocus,
                        onPrimaryDirectionUp = { headerFocusRequester.requestFocus() },
                        onNavigateToDetail = onNavigateToDetail,
                        onPlayEpisode = requestPlay,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            }
        }
    }

    versionChoice?.let { episode ->
        EpisodeVersionDialog(
            episode = episode,
            onDismiss = { versionChoice = null },
            onPlay = { version ->
                versionChoice = null
                onPlayEpisode(episode.withVersion(version))
            },
        )
    }
}

@Composable
private fun LibraryScreenHeader(
    viewModel: LibraryViewModel,
    searchQuery: String,
    searchActive: Boolean,
    headerFocusRequester: FocusRequester,
    contentFocusRequester: FocusRequester,
    onSearchQueryChange: (String) -> Unit,
    onSearchActiveChange: (Boolean) -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToSchedule: () -> Unit,
) {
    val scanState by viewModel.scanState.collectAsStateWithLifecycle()
    LibraryHeader(
        activeScan = scanState as? LibraryScanState.Scanning,
        searchQuery = searchQuery,
        searchActive = searchActive,
        headerFocusRequester = headerFocusRequester,
        contentFocusRequester = contentFocusRequester,
        onSearchQueryChange = onSearchQueryChange,
        onSearchActiveChange = onSearchActiveChange,
        onScan = { viewModel.scanNow() },
        onCancelScan = { viewModel.cancelScan() },
        onNavigateToSettings = onNavigateToSettings,
        onNavigateToSchedule = onNavigateToSchedule,
    )
}

@Composable
private fun LibraryHeader(
    activeScan: LibraryScanState.Scanning?,
    searchQuery: String,
    searchActive: Boolean,
    headerFocusRequester: FocusRequester,
    contentFocusRequester: FocusRequester,
    onSearchQueryChange: (String) -> Unit,
    onSearchActiveChange: (Boolean) -> Unit,
    onScan: () -> Unit,
    onCancelScan: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToSchedule: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.widthIn(min = 188.dp)
        ) {
            Text(
                text = libraryTitleLabel().resolve(),
                style = TvTypography.title,
                color = TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = librarySubtitleLabel().resolve(),
                style = TvTypography.body,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (searchActive) {
            TvTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                label = stringResource(R.string.library_search_library),
                modifier = Modifier.width(260.dp),
                requestInitialFocus = true,
            )
            TvButton(
                text = stringResource(R.string.library_close_search),
                icon = Icons.Filled.Close,
                onClick = { onSearchActiveChange(false) },
                modifier = Modifier.width(150.dp),
                secondary = true,
            )
        } else {
            TvButton(
                text = stringResource(R.string.library_search_action_btn),
                icon = Icons.Filled.Search,
                onClick = { onSearchActiveChange(true) },
                modifier = Modifier
                    .width(132.dp)
                    .focusRequester(headerFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                            contentFocusRequester.requestFocus()
                            true
                        } else {
                            false
                        }
                    },
                secondary = true,
            )
        }

        if (activeScan != null) {
            ScanProgressBanner(
                state = activeScan,
                onCancel = onCancelScan,
                modifier = Modifier.weight(1f)
            )
        } else {
            Spacer(Modifier.weight(1f))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton(
                text = libraryScheduleActionLabel().resolve(),
                icon = Icons.Filled.DateRange,
                onClick = onNavigateToSchedule,
                modifier = Modifier.width(132.dp),
                secondary = true,
            )
            if (activeScan == null) {
                TvButton(
                    text = libraryScanActionLabel().resolve(),
                    icon = Icons.Filled.Refresh,
                    onClick = onScan,
                    modifier = Modifier.width(132.dp)
                )
            }
            // Keep Settings out of any "initial focus" logic. On TV, reclaiming
            // focus into the top-right actions after the user starts navigating
            // feels like focus theft and breaks D-pad flow.
            TvButton(
                text = librarySettingsActionLabel().resolve(),
                onClick = onNavigateToSettings,
                modifier = Modifier.width(132.dp)
            )
        }
    }
}

@Composable
private fun EmptyState(
    message: String,
    buttonText: String,
    onClick: () -> Unit
) {
    val initialFocus = rememberInitialFocusHandle(key = buttonText)

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = message,
            color = TextSecondary,
            style = TvTypography.subtitle,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        TvButton(
            text = buttonText,
            onClick = onClick,
            modifier = initialFocus.modifier(),
        )
    }
}

@Composable
private fun ScanProgressBanner(
    state: LibraryScanState.Scanning,
    modifier: Modifier = Modifier,
    onCancel: () -> Unit
) {
    val cancelFocus = rememberInitialFocusHandle(
        key = Unit,
        enabled = state.canCancel,
        initialDelayMillis = 50,
    )

    Row(
        modifier = modifier
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(DarkSurface)
            .border(1.dp, AnimeRed.copy(alpha = 0.42f), RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LoadingIndicator(
            modifier = Modifier.size(34.dp),
            color = AnimeRed
        )
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = libraryScanningTitle().resolve(),
                color = TextPrimary,
                style = TvTypography.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = scanProgressDetail(state),
                color = TextSecondary,
                style = TvTypography.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (state.canCancel) {
            Spacer(Modifier.width(12.dp))
            TvButton(
                text = libraryCancelScanActionLabel().resolve(),
                onClick = onCancel,
                modifier = Modifier
                    .width(132.dp)
                    .then(cancelFocus.modifier()),
                secondary = true
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun scanProgressDetail(state: LibraryScanState.Scanning): String {
    val files = libraryFilesScannedLabel(state.filesScanned).resolve()
    val path = state.currentPath.trim()
    return if (path.isBlank()) files else "$files · $path"
}

private const val LibraryPosterColumns = 6

@Composable
private fun LibraryContent(
    seriesContinueWatching: List<LibraryContinueWatchingAnime>,
    recentlyAdded: List<Anime>,
    allAnime: List<Anime>,
    posterWallArrangement: PosterWallArrangement,
    scanNotice: UiMessage?,
    searchQuery: String,
    initialContentFocus: InitialFocusHandle,
    onPrimaryDirectionUp: () -> Unit,
    onNavigateToDetail: (String) -> Unit,
    onPlayEpisode: (Episode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val normalizedQuery = searchQuery.trim()
    val library = remember(allAnime, normalizedQuery) {
        allAnime
            .distinctBy { it.id }
            .filter { it.matchesLibraryQuery(normalizedQuery) }
            .sortedBy { it.displayTitle() }
    }
    val posterWallSections = remember(library, posterWallArrangement) {
        library.posterWallSections(posterWallArrangement)
    }
    val featured = remember(library) {
        library.sortedWith(
            compareByDescending<Anime> { it.rating }
                .thenByDescending { it.episodeCount }
                .thenBy { it.displayTitle() }
        ).take(8)
    }
    val recentItems = remember(recentlyAdded) {
        recentlyAdded.filter { it.id.isNotBlank() }
    }
    val seriesContinueItems = remember(seriesContinueWatching) {
        seriesContinueWatching.filter { it.anime.id.isNotBlank() }
    }
    val searchRows = remember(library, normalizedQuery) {
        if (normalizedQuery.isEmpty()) emptyList() else library.chunked(LibraryPosterColumns)
    }
    val posterRows = remember(posterWallSections) {
        posterWallSections.map { section ->
            section.title to section.anime.filter { it.id.isNotBlank() }.chunked(LibraryPosterColumns)
        }
    }
    val initialContentModifier = initialContentFocus.modifier()
    val firstSearchId = searchRows.firstOrNull()?.firstOrNull()?.id

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        if (scanNotice != null) {
            item(key = "scan-notice") {
                val noticeColor = if (scanNotice is UiMessage.Error) WarningYellow else ProgressGreen
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 18.dp)
                        .background(noticeColor.copy(alpha = 0.12f))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = scanNotice.text.resolve(),
                        style = TvTypography.body,
                        color = TextPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (normalizedQuery.isNotEmpty()) {
            item(key = "search-header") {
                SectionHeader(
                    title = stringResource(R.string.library_search_results),
                    trailing = libraryCollectedCountLabel(library.size).resolve(),
                )
            }
            if (searchRows.isEmpty()) {
                item(key = "search-empty") {
                    Text(
                        text = stringResource(R.string.library_no_match),
                        style = TvTypography.body,
                        color = TextSecondary,
                    )
                }
            } else {
                items(
                    items = searchRows,
                    key = { row -> "search-${row.first().id}" },
                ) { row ->
                    LibraryPosterRow(
                        row = row,
                        onNavigateToDetail = onNavigateToDetail,
                        focusedAnimeId = firstSearchId,
                        focusedModifier = initialContentModifier,
                        modifier = Modifier.padding(bottom = 18.dp),
                    )
                }
            }
        }

        if (normalizedQuery.isEmpty() && featured.isNotEmpty()) {
            item(key = "featured") {
                SectionHeader(
                    title = libraryFeaturedSectionTitle().resolve(),
                    trailing = libraryCollectedCountLabel(library.size).resolve(),
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(end = 24.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 30.dp),
                ) {
                    items(featured, key = { it.id }) { anime ->
                        FeatureAnimeCard(
                            anime = anime,
                            onClick = { onNavigateToDetail(anime.id) },
                            onDirectionUp = if (anime.id == featured.first().id) onPrimaryDirectionUp else null,
                            modifier = if (anime.id == featured.first().id) {
                                initialContentModifier
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }
        }

        if (normalizedQuery.isEmpty() && seriesContinueItems.isNotEmpty()) {
            item(key = "series-continue") {
                SectionHeader(title = librarySeriesContinueTitle().resolve())
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(end = 24.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 30.dp),
                ) {
                    items(seriesContinueItems, key = { it.anime.id }) { item ->
                        AnimePosterCard(
                            anime = item.anime,
                            subtitle = librarySeriesContinueSubtitle(item.episode.episodeNumber),
                            progress = item.progress?.let { item.episode.progressFraction(it) } ?: 0f,
                            onClick = { onPlayEpisode(item.episode) },
                        )
                    }
                }
            }
        }

        if (normalizedQuery.isEmpty() && recentItems.isNotEmpty()) {
            item(key = "recent") {
                SectionHeader(title = libraryRecentlyAddedSectionTitle().resolve())
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(end = 24.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 30.dp),
                ) {
                    items(recentItems, key = { it.id }) { anime ->
                        AnimePosterCard(
                            anime = anime,
                            onClick = { onNavigateToDetail(anime.id) },
                        )
                    }
                }
            }
        }

        if (normalizedQuery.isEmpty() && posterRows.isNotEmpty()) {
            item(key = "poster-wall-header") {
                SectionHeader(title = libraryPosterWallSectionTitle().resolve())
            }
            for ((sectionIndex, entry) in posterRows.withIndex()) {
                val (sectionTitle, rows) = entry
                if (sectionTitle != null && sectionTitle.fallback.isNotBlank()) {
                    item(key = "poster-section-$sectionIndex") {
                        Text(
                            text = sectionTitle.resolve(),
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
                    LibraryPosterRow(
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
private fun LibraryPosterRow(
    row: List<Anime>,
    onNavigateToDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
    focusedAnimeId: String? = null,
    focusedModifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        row.forEach { anime ->
            AnimePosterCard(
                anime = anime,
                width = 170.dp,
                height = 254.dp,
                onClick = { onNavigateToDetail(anime.id) },
                modifier = if (anime.id == focusedAnimeId) focusedModifier else Modifier,
            )
        }
    }
}

internal fun Anime.matchesLibraryQuery(query: String): Boolean {
    val normalized = query.trim()
    return normalized.isEmpty() || listOfNotNull(title, titleCn, id).any { it.contains(normalized, ignoreCase = true) }
}

@Composable
private fun SectionHeader(
    title: String,
    trailing: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = TvTypography.subtitle,
            color = TextPrimary
        )
        if (!trailing.isNullOrBlank()) {
            Text(
                text = trailing,
                style = TvTypography.body,
                color = TextSecondary
            )
        }
    }
}
