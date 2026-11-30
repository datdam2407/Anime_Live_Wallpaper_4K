package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.domain.model.AppWallpaper
import com.example.ui.components.WallpaperStaggeredCard
import com.example.ui.navigation.DetailRoute
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R

private enum class FavoriteTab(
    val label: String,
    val feedSource: String,
) {
    ALL("All", DetailRoute.FEED_FAVORITES),
    ARTWORKS("Artworks", DetailRoute.FEED_FAVORITES_STATIC),
    SPATIAL_3D("3D Spatial", DetailRoute.FEED_FAVORITES),
    LIVE("Live", DetailRoute.FEED_FAVORITES_LIVE),
    DOUBLE("Double", DetailRoute.FEED_FAVORITES),
    MATCHING("Matching", DetailRoute.FEED_FAVORITES),
}

internal fun isDoubleFavorite(wallpaper: AppWallpaper): Boolean {
    return wallpaper.id.startsWith("double_") ||
        wallpaper.id.startsWith("dbl_") ||
        (wallpaper.tags.any { it.equals("lockscreen", ignoreCase = true) } &&
            wallpaper.tags.any { it.equals("homescreen", ignoreCase = true) }) ||
        wallpaper.category.equals("Double", ignoreCase = true)
}

internal fun isMatchingFavorite(wallpaper: AppWallpaper): Boolean {
    return wallpaper.id.startsWith("matching_")
}

internal fun isSpatialFavorite(wallpaper: AppWallpaper): Boolean {
    return wallpaper.id.startsWith("spatial_")
}

internal fun isStaticArtworkFavorite(wallpaper: AppWallpaper): Boolean {
    return !wallpaper.isLive &&
        !isSpatialFavorite(wallpaper) &&
        !isDoubleFavorite(wallpaper) &&
        !isMatchingFavorite(wallpaper)
}

private fun matchesFavoriteTab(wallpaper: AppWallpaper, tab: FavoriteTab): Boolean {
    return when (tab) {
        FavoriteTab.ALL -> true
        FavoriteTab.LIVE -> wallpaper.isLive
        FavoriteTab.SPATIAL_3D -> !wallpaper.isLive && isSpatialFavorite(wallpaper)
        FavoriteTab.DOUBLE -> !wallpaper.isLive && isDoubleFavorite(wallpaper)
        FavoriteTab.MATCHING -> !wallpaper.isLive && isMatchingFavorite(wallpaper)
        FavoriteTab.ARTWORKS -> isStaticArtworkFavorite(wallpaper)
    }
}

@Composable
fun FavoritesScreen(
    favorites: List<AppWallpaper>,
    onOpenDetail: (Int, String) -> Unit,
    onToggleFavorite: (AppWallpaper) -> Unit,
    onExploreClick: () -> Unit,
    onBack: (() -> Unit)? = null,
    onOpenWallpaper: ((AppWallpaper, Int, String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var selectedTab by rememberSaveable { mutableStateOf(FavoriteTab.ALL) }
    val filtered = remember(favorites, selectedTab) {
        favorites.filter { matchesFavoriteTab(it, selectedTab) }.distinctBy { it.id }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid),
    ) {
        val columnCount = if (maxWidth >= 600.dp) 5 else 3

        Column(modifier = Modifier.fillMaxSize()) {
            // Header: Back + "Favorites" + item count pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (onBack != null) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("favorites_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = InkWhite,
                            )
                        }
                    }
                    Text(
                        text = stringResource(id = R.string.favorites_screen_title),
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        color = InkWhite,
                        modifier = Modifier.padding(start = if (onBack == null) 4.dp else 0.dp),
                    )
                }
                Surface(
                    color = CrimsonBlade.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        text = "${favorites.size} ITEMS",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        color = CrimsonBlade,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            // Sleek horizontal pill filter bar (All, Artworks, 3D Spatial, Live, Double, Matching)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("favorites_filter_row"),
            ) {
                items(
                    items = FavoriteTab.entries,
                    key = { it.name },
                ) { tab ->
                    val isSelected = selectedTab == tab
                    val pillShape = RoundedCornerShape(50)
                    Surface(
                        shape = pillShape,
                        color = if (isSelected) CrimsonBlade else ObsidianSurfaceElevated,
                        modifier = Modifier
                            .clip(pillShape)
                            .clickable { selectedTab = tab }
                            .testTag("favorites_filter_pill_${tab.name.lowercase()}"),
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = if (isSelected) InkWhite else InkMuted,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (filtered.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp)
                        .testTag("favorites_empty_state"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(CrimsonBlade.copy(alpha = 0.14f)),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FavoriteBorder,
                            contentDescription = null,
                            tint = CrimsonBlade,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = stringResource(id = R.string.favorites_empty_title),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                        color = InkWhite,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(id = R.string.favorites_empty_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(22.dp))
                    Button(
                        onClick = onExploreClick,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CrimsonBlade,
                            contentColor = InkWhite,
                        ),
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("favorites_explore_button"),
                    ) {
                        Text(
                            text = stringResource(id = R.string.favorites_explore_cta),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columnCount),
                    contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("favorites_grid"),
                ) {
                    itemsIndexed(
                        items = filtered,
                        key = { _, item -> item.id },
                    ) { filteredIndex, wallpaper ->
                        WallpaperStaggeredCard(
                            wallpaper = wallpaper,
                            staggeredRatio = 9f / 16f,
                            isFavorite = true,
                            compactMode = true,
                            onClick = {
                                if (onOpenWallpaper != null) {
                                    onOpenWallpaper(wallpaper, filteredIndex, selectedTab.feedSource)
                                } else {
                                    onOpenDetail(filteredIndex, selectedTab.feedSource)
                                }
                            },
                            onToggleFavorite = { onToggleFavorite(wallpaper) },
                        )
                    }
                }
            }
        }
    }
}
