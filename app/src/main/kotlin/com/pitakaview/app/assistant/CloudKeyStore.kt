package com.pitakaview.app.assistant

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Seals and opens small secrets. An interface so the store is tested without Android's keystore. */
interface Secrets {
    fun seal(plain: ByteArray): ByteArray
    fun open(sealed: ByteArray): ByteArray
}

/**
 * AES-GCM with a key that lives in Android's keystore and never leaves it. A sealed secret is useless on another
 * phone, or after a restore from backup: the owner then enters the key again.
 */
class KeystoreSecrets(private val alias: String = "fitaka-cloud-key") : Secrets {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_BYTES)) }
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

/**
 * The owner's Cloudflare key, kept on this phone only: in [file], which lives in the app's no-backup storage
 * (Android never copies it, so it is in neither the Google backup nor a backup file), with the token sealed by
 * [secrets]. A file that cannot be opened (another phone, a wiped keystore) counts as no key.
 */
class CloudKeyStore(private val file: File, private val secrets: Secrets) {
    private val lock = Mutex()
    private val present = MutableStateFlow<Boolean?>(null)

    /** Whether a key is saved: read from the file the first time, then kept up to date by [save] and [clear]. */
    val isSaved: Flow<Boolean> = flow {
        if (present.value == null) load()
        emitAll(present.filterNotNull())
    }

    /**
     * One look at, or change to, the key's file, under [lock], all of it off the caller's thread: the lock is taken
     * and given back there too, so a caller on the main thread never holds it while waiting to be run again (see
     * ChatStore.locked, where that stopped a test run on 2026-12-03).
     */
    private suspend fun <T> locked(work: () -> T): T = withContext(Dispatchers.IO) { lock.withLock { work() } }

    suspend fun load(): CloudKey? = locked { read().also { present.value = it != null } }

    suspend fun save(key: CloudKey) = locked {
        val json = JsonObject().apply {
            addProperty("account", key.accountId.trim())
            addProperty("token", Base64.getEncoder().encodeToString(secrets.seal(key.token.trim().toByteArray(Charsets.UTF_8))))
        }
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".new")
        temp.writeText(json.toString())
        if (!temp.renameTo(file)) {
            temp.delete()
            error("The key could not be saved")
        }
        present.value = true
    }

    suspend fun clear() = locked {
        file.delete()
        present.value = false
    }

    /** Called under [lock], off the caller's thread. */
    private fun read(): CloudKey? {
        if (!file.isFile) return null
        return runCatching {
            val json = JsonParser.parseString(file.readText()).asJsonObject
            val token = secrets.open(Base64.getDecoder().decode(json.get("token").asString)).toString(Charsets.UTF_8)
            CloudKey(json.get("account").asString, token)
        }.getOrNull()
    }
}
