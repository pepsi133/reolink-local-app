package org.reolinklocal.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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

/** The camera list. The file is encrypted with a key that never leaves Android Keystore. */
class CameraStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "cameras"))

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
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = cipher.doFinal(json.toString().toByteArray())
        val stream = file.startWrite()
        try {
            stream.write(cipher.iv)
            stream.write(encrypted)
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream)
            throw e
        }
        cameras = changed
    }

    private fun load(): List<Camera> {
        if (!file.baseFile.exists()) return emptyList()
        return try {
            val bytes = file.readFully()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
            val json = JSONArray(String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE)))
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
        } catch (_: GeneralSecurityException) {
            // The key is gone, for example after a restore on another phone. The list is then lost.
            emptyList()
        } catch (_: JSONException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "cameras"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
