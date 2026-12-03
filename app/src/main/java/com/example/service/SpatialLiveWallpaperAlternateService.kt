package com.example.service

/**
 * Secondary WallpaperService alias sharing the exact same OpenGL ES 2.0 3D Spatial engine as
 * [SpatialLiveWallpaperService]. Alternating between primary and alternate components
 * prevents Android's system LiveWallpaperPreview from skipping the screen-destination
 * prompt or silently rolling back when switching between 3D Spatial wallpapers repeatedly.
 */
class SpatialLiveWallpaperAlternateService : SpatialLiveWallpaperService()
