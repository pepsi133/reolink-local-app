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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        val app = application as LocalApp
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface {
                    KeepScreenOn(app.downloads.state.collectAsState().value is DownloadState.Running)
                    App(app.store, app.logins)
                }
            }
        }
    }
}

private enum class Screen { GRID, LIVE, PLAYBACK, EDIT, BULK }

@Composable
private fun App(store: CameraStore, logins: LoginStore) {
    val cameras = store.cameras
    var screen by rememberSaveable { mutableStateOf(Screen.GRID) }
    var cameraId by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = cameras.firstOrNull { it.id == cameraId }
    val toGrid = { screen = Screen.GRID }

    val toLive = { screen = Screen.LIVE }

    BackHandler(enabled = screen != Screen.GRID) { if (screen == Screen.PLAYBACK) toLive() else toGrid() }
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
        screen == Screen.BULK -> BulkAddScreen(store, logins, onBack = toGrid)
        screen == Screen.LIVE && camera != null -> LiveScreen(
            camera,
            onPlayback = { screen = Screen.PLAYBACK },
            onEdit = { screen = Screen.EDIT },
            onBack = toGrid,
        )
        screen == Screen.PLAYBACK && camera != null -> PlaybackScreen(camera, onBack = toLive)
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
            onAddSeveral = { screen = Screen.BULK },
        )
    }
}
