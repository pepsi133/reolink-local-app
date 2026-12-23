package org.reolinklocal.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        val store = (application as LocalApp).store
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface { App(store) }
            }
        }
    }
}

private enum class Screen { GRID, LIVE, EDIT }

@Composable
private fun App(store: CameraStore) {
    val cameras = store.cameras
    var screen by rememberSaveable { mutableStateOf(Screen.GRID) }
    var cameraId by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = cameras.firstOrNull { it.id == cameraId }
    val toGrid = { screen = Screen.GRID }

    BackHandler(enabled = screen != Screen.GRID, onBack = toGrid)
    when {
        screen == Screen.EDIT -> EditScreen(
            camera,
            onSave = {
                store.save(it)
                toGrid()
            },
            onDelete = {
                store.delete(it.id)
                toGrid()
            },
            onBack = toGrid,
        )
        screen == Screen.LIVE && camera != null -> LiveScreen(camera, onEdit = { screen = Screen.EDIT }, onBack = toGrid)
        else -> GridScreen(
            cameras,
            onOpen = {
                cameraId = it.id
                screen = Screen.LIVE
            },
            onAdd = {
                cameraId = null
                screen = Screen.EDIT
            },
        )
    }
}
