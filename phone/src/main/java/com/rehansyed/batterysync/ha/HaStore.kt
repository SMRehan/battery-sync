package com.rehansyed.batterysync.ha

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.rehansyed.batterysync.shared.HomeAssistant
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The Home Assistant long-lived access token, encrypted with an AES-GCM key that lives in the Android Keystore
 * (it never leaves the phone's secure hardware). The ciphertext is a file in `no_backup/`, so neither Android's
 * backup nor battery-sync's own backup carries it; after a restore on another phone the user pastes the token again.
 */
class HaTokenStore(context: Context) {
    private val file = File(context.applicationContext.noBackupFilesDir, FILE)

    val hasToken: Boolean get() = file.isFile

    fun save(token: String) {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.doFinal(token.trim().toByteArray(Charsets.UTF_8))
        val tmp = File(file.parentFile, "$FILE.tmp")
        tmp.writeBytes(byteArrayOf(VERSION) + cipher.iv + sealed)
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    /** The token, or null when none is saved or it can't be decrypted (a restored file without its key): then it is cleared. */
    fun load(): String? {
        if (!file.isFile) return null
        return runCatching {
            val bytes = file.readBytes()
            require(bytes.size > 1 + IV_BYTES && bytes[0] == VERSION)
            val iv = bytes.copyOfRange(1, 1 + IV_BYTES)
            val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
            String(cipher.doFinal(bytes, 1 + IV_BYTES, bytes.size - 1 - IV_BYTES), Charsets.UTF_8)
        }.getOrElse {
            clear()
            null
        }
    }

    fun clear() {
        file.delete()
        runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(ALIAS) }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val FILE = "home-assistant-token.bin"
        const val ALIAS = "battery-sync-home-assistant-token"
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val VERSION: Byte = 1
    }
}

/** Address, ticked sensors and the last sync's outcome. Never the token (see [HaTokenStore]). */
data class HaConfig(
    val baseUrl: String = "",
    val selections: List<HomeAssistant.Selection> = emptyList(),
    /** Last sync that read every ticked sensor. */
    val lastOkMs: Long = 0L,
    /** The last sync's problem in words, null after a good one. */
    val lastError: String? = null,
    val lastErrorMs: Long = 0L,
    /** 0 until the sensors ticked before links existed were matched to devices ([HaLinks.migrate]); [HaStore.LINKS_VERSION] after. */
    val linksVersion: Int = 0,
    /** 0 until the sensors ticked before models were kept had their registry model read once; [HaStore.MODELS_VERSION] after. */
    val modelsVersion: Int = 0,
) {
    val configured: Boolean get() = baseUrl.isNotEmpty()
}

/** Plain SharedPreferences ("home_assistant"); a [StateFlow] so the screens follow syncs. */
class HaStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("home_assistant", Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(read())
    val config: StateFlow<HaConfig> = _config

    private fun read(): HaConfig = HaConfig(
        baseUrl = prefs.getString(KEY_URL, "").orEmpty(),
        selections = prefs.getString(KEY_SELECTIONS, null)?.let {
            runCatching { Protocol.json.decodeFromString(ListSerializer(HomeAssistant.Selection.serializer()), it) }.getOrNull()
        } ?: emptyList(),
        lastOkMs = prefs.getLong(KEY_OK, 0L),
        lastError = prefs.getString(KEY_ERROR, null),
        lastErrorMs = prefs.getLong(KEY_ERROR_MS, 0L),
        linksVersion = prefs.getInt(KEY_LINKS, 0),
        modelsVersion = prefs.getInt(KEY_MODELS, 0),
    )

    @Synchronized
    fun update(transform: (HaConfig) -> HaConfig): HaConfig {
        val next = transform(read())
        prefs.edit()
            .putString(KEY_URL, next.baseUrl)
            .putString(KEY_SELECTIONS, Protocol.json.encodeToString(ListSerializer(HomeAssistant.Selection.serializer()), next.selections))
            .putLong(KEY_OK, next.lastOkMs)
            .putString(KEY_ERROR, next.lastError)
            .putLong(KEY_ERROR_MS, next.lastErrorMs)
            .putInt(KEY_LINKS, next.linksVersion)
            .putInt(KEY_MODELS, next.modelsVersion)
            .commit()
        _config.value = next
        return next
    }

    fun current(): HaConfig = _config.value

    @Synchronized
    fun clear() {
        prefs.edit().clear().commit()
        _config.value = HaConfig()
    }

    companion object {
        private const val KEY_URL = "base_url"
        private const val KEY_SELECTIONS = "selections"
        private const val KEY_OK = "last_ok_ms"
        private const val KEY_ERROR = "last_error"
        private const val KEY_ERROR_MS = "last_error_ms"
        private const val KEY_LINKS = "links_version"
        private const val KEY_MODELS = "models_version"

        /** Bumped when the link rules change enough to match the ticked sensors again. */
        const val LINKS_VERSION = 1

        /** Bumped when the registry model is kept on a ticked sensor: older selections read it once. */
        const val MODELS_VERSION = 1

        @Volatile private var instance: HaStore? = null
        fun get(context: Context): HaStore = instance ?: synchronized(this) {
            instance ?: HaStore(context).also { instance = it }
        }
    }
}
