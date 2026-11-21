package com.meloadryan.auditkm

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class DriverSessionStore(context: Context) {
    private val storage = AtomicFile(File(context.noBackupFilesDir, "driver-session.bin"))

    fun restore(): DriverSession? {
        DriverSessionRegistry.current?.takeUnless { it.closed }?.let { return it }

        val encrypted = try {
            storage.readFully()
        } catch (_: FileNotFoundException) {
            return null
        }

        require(encrypted.size > IV_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(),
            GCMParameterSpec(128, encrypted.copyOfRange(0, IV_SIZE))
        )
        val data = JSONObject(cipher.doFinal(encrypted.copyOfRange(IV_SIZE, encrypted.size)).decodeToString())

        return DriverSession(
            username = data.getString("username"),
            role = data.optString("role", "DRIVER"),
            accessToken = data.getString("access"),
            refreshToken = data.getString("refresh"),
            sessionStore = this
        )
    }

    fun save(session: DriverSession) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == IV_SIZE)

        val data = JSONObject()
            .put("username", session.username)
            .put("role", session.role)
            .put("access", session.accessToken)
            .put("refresh", session.refreshToken)
        val encrypted = cipher.iv + cipher.doFinal(data.toString().encodeToByteArray())

        val output = storage.startWrite()
        try {
            output.write(encrypted)
            storage.finishWrite(output)
        } catch (failure: Exception) {
            storage.failWrite(output)
            throw failure
        }
    }

    fun clear() = storage.delete()

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
            }
            .generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "auditkm.driver.session"
        const val IV_SIZE = 12
    }
}
