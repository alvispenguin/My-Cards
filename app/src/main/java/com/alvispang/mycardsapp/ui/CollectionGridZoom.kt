package com.alvispang.mycardsapp.ui

private const val ZOOM_STEP = 1.2f

internal data class CollectionGridZoom(val columns: Int, val accumulatedZoom: Float = 1f) {
    fun apply(zoom: Float): CollectionGridZoom {
        require(columns in 1..4 && accumulatedZoom.isFinite() && accumulatedZoom > 0f)
        require(zoom.isFinite() && zoom > 0f)

        var nextColumns = columns
        var nextZoom = accumulatedZoom * zoom
        while (nextZoom >= ZOOM_STEP && nextColumns > 1) {
            nextColumns--
            nextZoom /= ZOOM_STEP
        }
        while (nextZoom <= 1f / ZOOM_STEP && nextColumns < 4) {
            nextColumns++
            nextZoom *= ZOOM_STEP
        }
        if ((nextColumns == 1 && nextZoom > 1f) ||
            (nextColumns == 4 && nextZoom < 1f)
        ) {
            nextZoom = 1f
        }
        return CollectionGridZoom(nextColumns, nextZoom)
    }
}
