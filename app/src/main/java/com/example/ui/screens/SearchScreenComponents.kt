package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.domain.model.LiveSearchSuggestion
import com.example.domain.model.SearchSuggestionType
import com.kuroanimelivewallpapers.app.R

private val SEARCH_CATEGORY_BOTTOM_SCRIM = Brush.verticalGradient(
    0.0f to Color.Transparent,
    0.45f to Color.Transparent,
    1.0f to SearchCategoryScrimEnd,
)

@Composable
internal fun SearchStickyHeader(
    query: String,
    isFocused: Boolean,
    activeFilterChips: List<SearchActiveFilterChip>,
    onQueryChange: (String) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onClearQuery: () -> Unit,
    onRemoveActiveChip: (String) -> Unit,
    onClearAllFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SearchCanvas)
            .statusBarsPadding()
            .padding(top = 10.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Full-width Rounded Search Bar (48dp, RoundedCornerShape(24.dp))
        val barShape = RoundedCornerShape(24.dp)
        val barBorderColor = if (isFocused) SearchAccent else SearchBorder
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(48.dp)
                .clip(barShape)
                .background(SearchSurface1)
                .border(1.dp, barBorderColor, barShape)
                .padding(start = 14.dp, end = 4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = if (isFocused) SearchAccent else SearchTextMuted,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f),
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(id = R.string.search_screen_hint),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = SearchTextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = SearchTextPrimary,
                        fontSize = 14.5.sp,
                    ),
                    cursorBrush = SolidColor(SearchAccent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onFocusChanged(it.isFocused) }
                        .testTag("search_screen_input"),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = onClearQuery,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("search_screen_clear"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear search",
                        tint = SearchTextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // Active Filters bar (shown whenever any filter/query is active)
        if (activeFilterChips.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_active_filters_row"),
            ) {
                items(
                    items = activeFilterChips,
                    key = { "active_${it.key}" },
                    contentType = { "active_filter_chip" },
                ) { chip ->
                    Surface(
                        onClick = { onRemoveActiveChip(chip.key) },
                        shape = RoundedCornerShape(50),
                        color = SearchSurface2,
                        border = BorderStroke(1.dp, SearchAccent.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .height(30.dp)
                            .testTag("search_active_chip_${chip.key}"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(start = 10.dp, end = 8.dp),
                        ) {
                            Text(
                                text = chip.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = SearchTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove ${chip.label}",
                                tint = SearchTextMuted,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
                item(
                    key = "active_clear_all",
                    contentType = "active_filter_clear_all",
                ) {
                    Text(
                        text = stringResource(id = R.string.search_clear_all),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = SearchAccent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onClearAllFilters)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("search_clear_all_filters"),
                    )
                }
            }
        }
    }
}

private val DOUBLE_BANNER_FALLBACK_GRADIENT = Brush.linearGradient(
    colors = listOf(
        Color(0xFF280D24),
        Color(0xFF4C1130),
        Color(0xFF1D1538),
        Color(0xFF0C273A),
    ),
)

private val DOUBLE_BANNER_ACCENT_SHEEN = Brush.horizontalGradient(
    colors = listOf(
        Color(0x66E11D48),
        Color(0x28EC4899),
        Color(0x3806B6D4),
    ),
)

private val DOUBLE_BANNER_RIBBON_YELLOW = Color(0xFFFACC15)

@Composable
internal fun SearchDoubleWallpapersBanner(
    previewImageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val bannerShape = RoundedCornerShape(16.dp)
    val bannerCd = stringResource(id = R.string.search_double_banner_cd)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(bannerShape)
            .clipToBounds()
            .background(DOUBLE_BANNER_FALLBACK_GRADIENT)
            .border(1.dp, Color.White.copy(alpha = 0.14f), bannerShape)
            .clickable(role = Role.Button, onClickLabel = bannerCd, onClick = onClick)
            .testTag("search_double_wallpapers_banner"),
        contentAlignment = Alignment.Center,
    ) {
        if (!previewImageUrl.isNullOrBlank()) {
            val request = remember(previewImageUrl) {
                ImageRequest.Builder(context)
                    .data(previewImageUrl)
                    .size(720, 220)
                    .precision(Precision.INEXACT)
                    .scale(Scale.FILL)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(180)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = bannerCd,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(DOUBLE_BANNER_ACCENT_SHEEN),
            )
        }

        // Soft dark scrim so banner title remains ultra-crisp over any artwork
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.38f)),
        )

        // Centered bold uppercase title with subtle drop shadow
        Text(
            text = stringResource(id = R.string.search_double_banner_title),
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.2.sp,
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.65f),
                    offset = Offset(0f, 2f),
                    blurRadius = 6f,
                ),
            ),
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 36.dp),
        )

        // 45-degree diagonal "NEW" ribbon at top-right corner, clipped cleanly to banner corners
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 24.dp, y = 10.dp)
                .width(84.dp)
                .height(18.dp)
                .graphicsLayer { rotationZ = 45f }
                .background(DOUBLE_BANNER_RIBBON_YELLOW)
                .testTag("search_double_banner_new_ribbon"),
        ) {
            Text(
                text = stringResource(id = R.string.search_double_banner_new),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                ),
                color = Color(0xFF0A0A0F),
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchInstantSuggestionsPanel(
    query: String,
    suggestions: List<LiveSearchSuggestion>,
    trendingQueries: List<String>,
    onSelectSuggestion: (LiveSearchSuggestion) -> Unit,
    onSelectTrending: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasTypedSuggestions = query.isNotBlank() && suggestions.isNotEmpty()
    val hasTrending = query.isBlank() && trendingQueries.isNotEmpty()
    if (!hasTypedSuggestions && !hasTrending) return

    Surface(
        color = SearchSurface1,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, SearchBorder),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("search_instant_suggestions_panel"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.TrendingUp,
                    contentDescription = null,
                    tint = SearchAccent,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(
                        id = if (hasTypedSuggestions) {
                            R.string.search_instant_suggestions
                        } else {
                            R.string.search_trending_searches
                        },
                    ),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = SearchTextMuted,
                )
            }

            if (hasTypedSuggestions) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    suggestions.take(6).forEach { suggestion ->
                        val badgeText = when (suggestion.type) {
                            SearchSuggestionType.SERIES -> "Series"
                            SearchSuggestionType.TAG -> "Tag"
                            SearchSuggestionType.CATEGORY -> "Category"
                            SearchSuggestionType.TITLE -> "Match"
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectSuggestion(suggestion) }
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                                .testTag("search_suggestion_${suggestion.query.lowercase().replace(' ', '_')}"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = SearchTextMuted,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = suggestion.label,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                                    color = SearchTextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Surface(
                                color = SearchSurface2,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, SearchBorder),
                            ) {
                                Text(
                                    text = badgeText,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = SearchTextMuted,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    trendingQueries.take(8).forEach { term ->
                        Surface(
                            onClick = { onSelectTrending(term) },
                            color = SearchSurface2,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, SearchBorder),
                            modifier = Modifier.testTag(
                                "search_trending_term_${term.lowercase().replace(' ', '_')}",
                            ),
                        ) {
                            Text(
                                text = term,
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                                color = SearchTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchRecentSection(
    recentSearches: List<String>,
    onSelectRecent: (String) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (recentSearches.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = stringResource(id = R.string.search_recent_title),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = SearchTextPrimary,
            )
            Text(
                text = stringResource(id = R.string.search_clear_filter),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = SearchAccent,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onClearAll)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("search_recent_clear"),
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("search_recent_row"),
        ) {
            items(
                items = recentSearches,
                key = { "recent_${it.lowercase()}" },
                contentType = { "recent_search_chip" },
            ) { term ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = SearchSurface1,
                    border = BorderStroke(1.dp, SearchBorder),
                    modifier = Modifier
                        .height(36.dp)
                        .testTag("search_recent_chip_${term.lowercase().replace(' ', '_')}"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clickable { onSelectRecent(term) }
                            .padding(start = 12.dp, end = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = SearchTextMuted,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = term,
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                            color = SearchTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 160.dp),
                        )
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable { onRemoveRecent(term) }
                                .testTag("search_recent_remove_${term.lowercase().replace(' ', '_')}"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove $term",
                                tint = SearchTextMuted,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchBrowseByColorSection(
    selectedColor: SearchColorSwatch?,
    onSelectColor: (SearchColorSwatch) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = stringResource(id = R.string.search_browse_by_color),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = SearchTextPrimary,
            )
            if (selectedColor != null) {
                Text(
                    text = selectedColor.label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = SearchAccent,
                    modifier = Modifier.testTag("search_selected_color_label"),
                )
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("search_browse_color_row"),
        ) {
            items(
                items = SEARCH_COLOR_SWATCHES,
                key = { "swatch_${it.id}" },
                contentType = { "color_swatch" },
            ) { swatch ->
                val isSelected = selectedColor?.id == swatch.id
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { onSelectColor(swatch) }
                        .padding(vertical = 2.dp)
                        .testTag("search_color_swatch_${swatch.id}"),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(if (isSelected) 46.dp else 40.dp)
                                .then(
                                    if (isSelected) {
                                        Modifier
                                            .border(2.dp, SearchAccent, CircleShape)
                                            .padding(3.dp)
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .then(
                                        if (!swatch.isSplitMonochrome) {
                                            Modifier.background(swatch.color)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .border(1.dp, SearchBorder, CircleShape),
                            ) {
                                if (swatch.isSplitMonochrome) {
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        drawRect(
                                            color = Color(0xFF0E0E14),
                                            topLeft = Offset.Zero,
                                            size = Size(size.width / 2f, size.height),
                                        )
                                        drawRect(
                                            color = Color(0xFFF4F4F8),
                                            topLeft = Offset(size.width / 2f, 0f),
                                            size = Size(size.width / 2f, size.height),
                                        )
                                    }
                                }
                                if (isSelected) {
                                    val checkBg = if (swatch.isSplitMonochrome) {
                                        SearchAccent
                                    } else {
                                        Color.Transparent
                                    }
                                    val checkTint = when {
                                        swatch.isSplitMonochrome -> SearchTextPrimary
                                        swatch.useDarkCheckmark -> Color(0xFF0A0A0F)
                                        else -> SearchTextPrimary
                                    }
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(checkBg),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "${swatch.label} selected",
                                            tint = checkTint,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = swatch.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (isSelected) SearchTextPrimary else SearchTextMuted,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SearchPopularSeriesSection(
    seriesList: List<SearchPopularSeriesItem>,
    selectedSeries: String?,
    onSelectSeries: (SearchPopularSeriesItem) -> Unit,
    onSeeAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (seriesList.isEmpty()) return
    val context = LocalContext.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = stringResource(id = R.string.search_popular_series),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = SearchTextPrimary,
            )
            Text(
                text = stringResource(id = R.string.search_see_all),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = SearchAccent,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onSeeAll)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("search_popular_series_see_all"),
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("search_popular_series_row"),
        ) {
            items(
                items = seriesList,
                key = { "series_card_${it.normalizedKey}" },
                contentType = { "popular_series_card" },
            ) { item ->
                val isSelected = selectedSeries?.equals(item.displayName, ignoreCase = true) == true
                val shape = RoundedCornerShape(16.dp)
                val borderColor = if (isSelected) SearchAccent else SearchBorder

                Surface(
                    onClick = { onSelectSeries(item) },
                    shape = shape,
                    color = SearchSurface1,
                    border = BorderStroke(1.dp, borderColor),
                    modifier = Modifier.testTag("search_popular_series_${item.normalizedKey}"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(SearchSurface2),
                        ) {
                            if (item.thumbnailUrl.isNotBlank()) {
                                val req = remember(item.thumbnailUrl) {
                                    ImageRequest.Builder(context)
                                        .data(item.thumbnailUrl)
                                        .size(132, 132)
                                        .precision(Precision.INEXACT)
                                        .scale(Scale.FILL)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .crossfade(false)
                                        .build()
                                }
                                AsyncImage(
                                    model = req,
                                    contentDescription = item.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }

                        // Vertically centered series title beside 44.dp thumbnail (no count line)
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = SearchTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 152.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchPopularTagsSection(
    tags: List<SearchPopularTagItem>,
    selectedTag: String?,
    onSelectTag: (SearchPopularTagItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tags.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(id = R.string.search_popular_tags),
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            ),
            color = SearchTextPrimary,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("search_popular_tags_flow"),
        ) {
            tags.forEach { item ->
                val isSelected = selectedTag?.equals(item.query, ignoreCase = true) == true
                Surface(
                    onClick = { onSelectTag(item) },
                    shape = RoundedCornerShape(50),
                    color = if (isSelected) SearchAccent.copy(alpha = 0.16f) else SearchSurface1,
                    border = BorderStroke(1.dp, if (isSelected) SearchAccent else SearchBorder),
                    modifier = Modifier
                        .height(38.dp)
                        .testTag("search_popular_tag_${item.query.lowercase().replace(' ', '_')}"),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) {
                        Text(
                            text = "#${item.tag}",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = SearchTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchTrendingCategoryCard(
    card: SearchTrendingCategoryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    val backdropBrush = remember(card.id) {
        Brush.linearGradient(colors = listOf(card.gradientStart, card.gradientEnd))
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .clip(shape)
            .background(backdropBrush)
            .border(1.dp, SearchBorder, shape)
            .clickable(onClick = onClick)
            .testTag("trending_category_${card.id}"),
    ) {
        if (card.coverUrl.isNullOrBlank()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize(),
            ) {
                Surface(
                    color = SearchCanvas.copy(alpha = 0.35f),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                    modifier = Modifier
                        .padding(bottom = 18.dp)
                        .size(40.dp),
                ) {
                    Icon(
                        imageVector = card.icon,
                        contentDescription = null,
                        tint = SearchTextPrimary.copy(alpha = 0.92f),
                        modifier = Modifier.padding(9.dp),
                    )
                }
            }
        } else {
            val request = remember(card.coverUrl) {
                ImageRequest.Builder(context)
                    .data(card.coverUrl)
                    .size(360, 480)
                    .precision(Precision.INEXACT)
                    .scale(Scale.FILL)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(120)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = card.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Bottom dark scrim: Color.Transparent -> Color(0xEB09090E) (88% black)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SEARCH_CATEGORY_BOTTOM_SCRIM),
        )

        // Compact top-right LIVE badge with red dot when live category
        if (card.isLiveCover) {
            Surface(
                color = Color(0xCC0A0A0F),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, SearchBorder),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .testTag("trending_category_live_badge_${card.id}"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(SearchAccent),
                    )
                    Text(
                        text = "LIVE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = SearchTextPrimary,
                    )
                }
            }
        }

        // Compact bold white category title only (no wallpaper count subtitle)
        Text(
            text = card.title,
            style = MaterialTheme.typography.titleSmall.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            ),
            color = SearchTextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
        )
    }
}

@Composable
internal fun SearchEmptyResultsCard(
    onResetFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = SearchSurface1,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, SearchBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("search_empty_results_card"),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(SearchSurface2)
                    .border(1.dp, SearchBorder, CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SearchOff,
                    contentDescription = null,
                    tint = SearchAccent,
                    modifier = Modifier.size(26.dp),
                )
            }
            Text(
                text = stringResource(id = R.string.search_empty_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = SearchTextPrimary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(id = R.string.search_empty_body),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                color = SearchTextMuted,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onResetFilters,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SearchAccent,
                    contentColor = SearchTextPrimary,
                ),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("search_reset_filters_button"),
            ) {
                Text(
                    text = stringResource(id = R.string.search_reset_filters),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
