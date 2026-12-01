package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object SplashRoute

@Serializable
data object HomeRoute

@Serializable
data object CategoriesRoute

@Serializable
data object AllAnimeSeriesRoute

@Serializable
data object SearchRoute

@Serializable
data object FavoritesRoute

@Serializable
data object SettingsRoute

@Serializable
data class DetailRoute(
    val startIndex: Int,
    val feedSource: String = FEED_MAIN,
) {
    companion object {
        const val FEED_MAIN = "MAIN"
        const val FEED_FAVORITES = "FAVORITES"
        const val FEED_FAVORITES_STATIC = "FAVORITES_STATIC"
        const val FEED_FAVORITES_LIVE = "FAVORITES_LIVE"
        const val FEED_COLLECTION = "COLLECTION"
        const val FEED_SERIES = "series"
        const val FEED_RATING = "RATING"
    }
}

@Serializable
data class SetupWallpaperRoute(
    val wallpaperId: String,
)

@Serializable
data class DoubleDetailRoute(
    val doubleId: String,
)

@Serializable
data class MatchingDetailRoute(
    val matchingId: String,
)

@Serializable
data class SpatialDetailRoute(
    val spatialId: String,
)

@Serializable
data class RatingDetailRoute(
    val wallpaperId: String,
)

@Serializable
data object PrivacyPolicyRoute
