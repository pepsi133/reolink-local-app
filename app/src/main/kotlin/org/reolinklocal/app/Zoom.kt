package org.reolinklocal.app

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput

/**
 * How a picture is enlarged inside its box. [scale] 1 shows the whole picture. [x] and [y] are the distance in pixels
 * from the centre of the box to the centre of the enlarged picture.
 */
data class Zoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    /**
     * The zoom after a move of the fingers. The point of the picture below the fingers stays below them.
     * [centreX] and [centreY] are the place of the fingers before the move, from the centre of the box.
     */
    fun moved(centreX: Float, centreY: Float, panX: Float, panY: Float, factor: Float, width: Float, height: Float): Zoom {
        val newScale = (scale * factor).coerceIn(1f, MAX_SCALE)
        val ratio = newScale / scale
        return Zoom(newScale, centreX + panX - (centreX - x) * ratio, centreY + panY - (centreY - y) * ratio).limited(width, height)
    }

    /** The same zoom, moved so that the picture covers the whole box. */
    fun limited(width: Float, height: Float): Zoom {
        val maxX = width * (scale - 1) / 2
        val maxY = height * (scale - 1) / 2
        return copy(x = x.coerceIn(-maxX, maxX), y = y.coerceIn(-maxY, maxY))
    }

    companion object {
        const val MAX_SCALE = 8f
        const val DOUBLE_TAP_SCALE = 2.5f
    }
}

class ZoomState {
    var zoom by mutableStateOf(Zoom())
}

/** Two fingers change the zoom, one finger moves the picture, and a double tap zooms in or shows all again. */
fun Modifier.zoomGestures(state: ZoomState): Modifier = this
    .pointerInput(state) {
        detectTransformGestures { centre, pan, factor, _ ->
            val width = size.width.toFloat()
            val height = size.height.toFloat()
            state.zoom = state.zoom.moved(centre.x - width / 2, centre.y - height / 2, pan.x, pan.y, factor, width, height)
        }
    }
    .pointerInput(state) {
        detectTapGestures(onDoubleTap = { tap ->
            val width = size.width.toFloat()
            val height = size.height.toFloat()
            state.zoom = if (state.zoom.scale > 1f) {
                Zoom()
            } else {
                Zoom().moved(tap.x - width / 2, tap.y - height / 2, 0f, 0f, Zoom.DOUBLE_TAP_SCALE, width, height)
            }
        })
    }

fun Modifier.zoomed(state: ZoomState): Modifier = graphicsLayer {
    // The box can change its size after the last gesture, for example when the phone rotates.
    val zoom = state.zoom.limited(size.width, size.height)
    scaleX = zoom.scale
    scaleY = zoom.scale
    translationX = zoom.x
    translationY = zoom.y
}
