package org.reolinklocal.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

class Camera(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val user: String,
    val password: String,
    /** True if a share link created the account. [password] is then the access key. */
    val isShared: Boolean = false,
) {
    override fun toString() = "Camera(***)"
}

fun newCameraId(): String = UUID.randomUUID().toString()

/** The camera list, in a [SecretFile]. */
class CameraStore(context: Context) {
    private val file = SecretFile(context, "cameras")

    /** Compose state, not a flow: a screen that opens right after a change must not see the old list. */
    var cameras: List<Camera> by mutableStateOf(load())
        private set

    /** Adds the camera, or replaces the one with the same id. */
    fun save(camera: Camera) {
        val isKnown = cameras.any { it.id == camera.id }
        write(if (isKnown) cameras.map { if (it.id == camera.id) camera else it } else cameras + camera)
    }

    fun delete(id: String) = write(cameras.filter { it.id != id })

    private fun write(changed: List<Camera>) {
        val json = JSONArray()
        for (camera in changed) {
            json.put(
                JSONObject()
                    .put("id", camera.id)
                    .put("name", camera.name)
                    .put("host", camera.host)
                    .put("port", camera.port)
                    .put("user", camera.user)
                    .put("password", camera.password)
                    .put("isShared", camera.isShared),
            )
        }
        file.write(json.toString())
        cameras = changed
    }

    private fun load(): List<Camera> {
        // Without the key, the list is lost.
        val text = file.read() ?: return emptyList()
        return try {
            val json = JSONArray(text)
            List(json.length()) { index ->
                val item = json.getJSONObject(index)
                Camera(
                    id = item.getString("id"),
                    name = item.getString("name"),
                    host = item.getString("host"),
                    port = item.getInt("port"),
                    user = item.getString("user"),
                    password = item.getString("password"),
                    isShared = item.optBoolean("isShared"),
                )
            }
        } catch (_: JSONException) {
            emptyList()
        }
    }
}
