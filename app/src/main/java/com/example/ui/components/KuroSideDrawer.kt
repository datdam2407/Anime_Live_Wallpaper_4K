package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FilterFrames
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PlayCircleFilled
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.HomeTab
import com.example.ui.theme.CrimsonBlade
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkWhite
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.ObsidianVoid
import com.kuroanimelivewallpapers.app.R

@Immutable
data class SidebarCategoryItem(
    val name: String,
    val count: Int = 0,
    val isDynamicFromJson: Boolean = false,
)

object SidebarCategoryOrder {
    val BASE_CATEGORIES: List<String> = listOf(
        "Anime",
        "Cars",
        "Games",
        "Sci-Fi",
        "City",
        "Nature",
        "Cute",
        "Abstract",
        "Comics",
        "Lifestyle",
        "TV & Movies",
    )

    private val baseKeyToCanonical: Map<String, String> =
        BASE_CATEGORIES.associateBy { normalizeCategoryKey(it) }

    private fun normalizeCategoryKey(raw: String): String {
        return raw.trim().lowercase().replace(Regex("\\s+"), " ")
    }

    /**
     * Merges live & static JSON categories with [BASE_CATEGORIES] using mandatory ordering:
     * 1. "Anime" is ALWAYS at index 0 (#1).
     * 2. Any dynamic category found in JSON that is NOT in [BASE_CATEGORIES] (e.g. "GTA 6", "Christmas")
     *    is ALWAYS inserted immediately at #2 (right after "Anime").
     * 3. All remaining categories from [BASE_CATEGORIES] follow in their canonical order.
     */
    fun buildOrderedCategories(
        staticCategories: Map<String, Int>,
        liveCategories: Map<String, Int> = emptyMap(),
    ): List<SidebarCategoryItem> {
        val mergedCounts = LinkedHashMap<String, Int>()
        val displayNames = LinkedHashMap<String, String>()

        fun absorb(source: Map<String, Int>) {
            for ((rawName, count) in source) {
                val trimmed = rawName.trim()
                if (trimmed.isEmpty() || trimmed.equals("All", ignoreCase = true)) continue
                val key = normalizeCategoryKey(trimmed)
                val canonical = baseKeyToCanonical[key] ?: trimmed
                displayNames.putIfAbsent(key, canonical)
                mergedCounts[key] = (mergedCounts[key] ?: 0) + count.coerceAtLeast(0)
            }
        }

        absorb(staticCategories)
        absorb(liveCategories)

        val animeKey = normalizeCategoryKey("Anime")
        val result = ArrayList<SidebarCategoryItem>(BASE_CATEGORIES.size + mergedCounts.size)

        // 1. "Anime" strictly #1
        result.add(
            SidebarCategoryItem(
                name = "Anime",
                count = mergedCounts[animeKey] ?: 0,
                isDynamicFromJson = false,
            ),
        )

        // 2. Dynamic categories from JSON (not in BASE_CATEGORIES) inserted immediately at #2
        val dynamicEntries = displayNames.entries
            .filter { (key, _) -> key !in baseKeyToCanonical }
            .sortedWith(
                compareByDescending<Map.Entry<String, String>> { mergedCounts[it.key] ?: 0 }
                    .thenBy { it.value.lowercase() },
            )
        for ((key, label) in dynamicEntries) {
            result.add(
                SidebarCategoryItem(
                    name = label,
                    count = mergedCounts[key] ?: 0,
                    isDynamicFromJson = true,
                ),
            )
        }

        // 3. Remaining BASE_CATEGORIES in canonical order
        for (baseName in BASE_CATEGORIES) {
            val key = normalizeCategoryKey(baseName)
            if (key == animeKey) continue
            result.add(
                SidebarCategoryItem(
                    name = baseName,
                    count = mergedCounts[key] ?: 0,
                    isDynamicFromJson = false,
                ),
            )
        }

        return result
    }
}

private val DRAWER_WALLPAPER_TABS: List<HomeTab> = listOf(
    HomeTab.DISCOVER,
    HomeTab.ARTWORKS,
    HomeTab.SPATIAL_3D,
    HomeTab.LIVE,
    HomeTab.DOUBLE,
    HomeTab.MATCHING,
    HomeTab.AI_ART,
    HomeTab.RATING,
)

@Composable
fun KuroSideDrawer(
    isOpen: Boolean,
    selectedTab: HomeTab,
    categories: List<SidebarCategoryItem>,
    onDismiss: () -> Unit,
    onSelectHomeTab: (HomeTab) -> Unit,
    onOpenFavorites: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onSelectCategory: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = isOpen) {
        onDismiss()
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val drawerWidth = minOf(maxWidth * 0.82f, 340.dp)

        // Translucent dark backdrop scrim (click outside to dismiss)
        AnimatedVisibility(
            visible = isOpen,
            enter = fadeIn(animationSpec = tween(220, easing = FastOutSlowInEasing)),
            exit = fadeOut(animationSpec = tween(180, easing = FastOutSlowInEasing)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.64f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    )
                    .testTag("kuro_drawer_scrim"),
            )
        }

        // Right-to-Left sliding sidebar panel
        AnimatedVisibility(
            visible = isOpen,
            enter = slideInHorizontally(
                animationSpec = tween(260, easing = FastOutSlowInEasing),
                initialOffsetX = { it },
            ),
            exit = slideOutHorizontally(
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                targetOffsetX = { it },
            ),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            Surface(
                color = ObsidianSurface,
                tonalElevation = 0.dp,
                shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp),
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .testTag("kuro_side_drawer"),
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .navigationBarsPadding(),
                ) {
                    // Header: "KURO" brand + Close button
                    item(
                        key = "drawer_header",
                        contentType = "drawer_header",
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val brandName = stringResource(id = R.string.home_brand_name)
                            val brandText = remember(brandName) {
                                buildAnnotatedString {
                                    if (brandName.length >= 4) {
                                        withStyle(SpanStyle(color = InkWhite)) {
                                            append(brandName.substring(0, 2))
                                        }
                                        withStyle(SpanStyle(color = CrimsonBlade)) {
                                            append(brandName.substring(2))
                                        }
                                    } else {
                                        withStyle(SpanStyle(color = InkWhite)) {
                                            append(brandName)
                                        }
                                    }
                                }
                            }
                            Text(
                                text = brandText,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.Black,
                                    fontSize = 22.sp,
                                    letterSpacing = 2.sp,
                                ),
                            )
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(ObsidianSurfaceElevated)
                                    .border(1.dp, HairlineBorder, CircleShape)
                                    .testTag("drawer_close_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(id = R.string.drawer_close_cd),
                                    tint = InkWhite,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    // Section 1: WALLPAPERS (2-column grid of 8 HomeTab buttons)
                    item(
                        key = "drawer_wallpapers_section",
                        contentType = "drawer_wallpapers_section",
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = stringResource(id = R.string.drawer_section_wallpapers),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp,
                                ),
                                color = InkMuted,
                            )

                            val rows = remember { DRAWER_WALLPAPER_TABS.chunked(2) }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                rows.forEach { rowTabs ->
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        rowTabs.forEach { tab ->
                                            val isSelected = tab == selectedTab
                                            DrawerWallpaperTabTile(
                                                tab = tab,
                                                isSelected = isSelected,
                                                onClick = {
                                                    onSelectHomeTab(tab)
                                                    onDismiss()
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (rowTabs.size == 1) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Section 2a: Favorites quick access
                    item(
                        key = "drawer_favorites_row",
                        contentType = "drawer_quick_action_row",
                    ) {
                        Surface(
                            onClick = {
                                onDismiss()
                                onOpenFavorites()
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = ObsidianSurfaceElevated,
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("drawer_favorites_button"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Favorite,
                                        contentDescription = null,
                                        tint = CrimsonBlade,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(id = R.string.favorites_screen_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = InkWhite,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = InkMuted,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    // Section 2b: Settings
                    item(
                        key = "drawer_settings_row",
                        contentType = "drawer_quick_action_row",
                    ) {
                        Surface(
                            onClick = {
                                onDismiss()
                                onOpenSettings()
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = ObsidianSurfaceElevated,
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("drawer_settings_button"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Settings,
                                        contentDescription = null,
                                        tint = CrimsonBlade,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(id = R.string.nav_settings),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = InkWhite,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = InkMuted,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    item(
                        key = "drawer_divider",
                        contentType = "drawer_divider",
                    ) {
                        HorizontalDivider(color = HairlineBorder)
                    }

                    // Section 3: All Categories header + circular total badge
                    item(
                        key = "drawer_categories_header",
                        contentType = "drawer_categories_header",
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp),
                        ) {
                            Text(
                                text = stringResource(id = R.string.drawer_all_categories),
                                style = MaterialTheme.typography.titleMedium,
                                color = InkWhite,
                                fontWeight = FontWeight.Bold,
                            )
                            Surface(
                                shape = CircleShape,
                                color = CrimsonBlade.copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, CrimsonBlade.copy(alpha = 0.5f)),
                                modifier = Modifier.testTag("drawer_categories_count_badge"),
                            ) {
                                Text(
                                    text = "${categories.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CrimsonBlade,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    // Category rows
                    val safeCategories = categories.distinctBy { it.name.lowercase() }
                    items(
                        items = safeCategories,
                        key = { "drawer_cat_${it.name.lowercase()}" },
                        contentType = { "drawer_category_row" },
                    ) { category ->
                        DrawerCategoryRow(
                            item = category,
                            onClick = {
                                onSelectCategory(category.name)
                                onDismiss()
                            },
                        )
                    }

                    item(
                        key = "drawer_bottom_spacer",
                        contentType = "drawer_bottom_spacer",
                    ) {
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerWallpaperTabTile(
    tab: HomeTab,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val icon: ImageVector = when (tab) {
        HomeTab.DISCOVER -> Icons.Rounded.Explore
        HomeTab.ARTWORKS -> Icons.Rounded.Image
        HomeTab.LIVE -> Icons.Rounded.PlayCircleFilled
        HomeTab.DOUBLE -> Icons.Rounded.FilterFrames
        HomeTab.MATCHING -> Icons.Rounded.Favorite
        HomeTab.SPATIAL_3D -> Icons.Rounded.Layers
        HomeTab.AI_ART -> Icons.Rounded.AutoAwesome
        HomeTab.RATING -> Icons.Rounded.Star
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) CrimsonBlade.copy(alpha = 0.16f) else ObsidianSurfaceElevated,
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) CrimsonBlade else HairlineBorder,
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("drawer_tab_${tab.name.lowercase()}"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSelected) CrimsonBlade else InkMuted,
                modifier = Modifier.size(17.dp),
            )
            Text(
                text = tab.label,
                style = MaterialTheme.typography.labelLarge,
                color = if (isSelected) InkWhite else InkWhite.copy(alpha = 0.85f),
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DrawerCategoryRow(
    item: SidebarCategoryItem,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(ObsidianVoid.copy(alpha = 0.55f))
            .border(0.8.dp, HairlineBorder.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("drawer_category_${item.name.lowercase().replace(' ', '_')}"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                imageVector = Icons.Rounded.Category,
                contentDescription = null,
                tint = if (item.isDynamicFromJson) CrimsonBlade else InkMuted,
                modifier = Modifier.size(17.dp),
            )
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                color = InkWhite,
                fontWeight = if (item.name == "Anime" || item.isDynamicFromJson) {
                    FontWeight.SemiBold
                } else {
                    FontWeight.Medium
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.isDynamicFromJson) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = CrimsonBlade.copy(alpha = 0.2f),
                ) {
                    Text(
                        text = "NEW",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                        ),
                        color = CrimsonBlade,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = "Browse ${item.name}",
            tint = InkMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}
