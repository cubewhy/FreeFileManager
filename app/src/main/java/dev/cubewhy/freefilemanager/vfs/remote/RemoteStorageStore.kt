package dev.cubewhy.freefilemanager.vfs.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class RemoteStorageStore(
    context: Context,
    private val registry: RemoteProtocolRegistry
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): List<RemoteStorageConfig> {
        val raw = prefs.getString(KEY_STORAGES_ENC, null) ?: return emptyList()
        val jsonText = runCatching { decrypt(raw) }.getOrNull() ?: return emptyList()
        val configs = runCatching {
            val array = JSONArray(jsonText)
            buildList {
                for (i in 0 until array.length()) {
                    parseConfig(array.getJSONObject(i))?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
        updateCache(configs)
        return configs
    }

    fun saveOrUpdate(config: RemoteStorageConfig): List<RemoteStorageConfig> {
        val current = load().toMutableList()
        val existingIdx = current.indexOfFirst { it.id == config.id }
        if (existingIdx >= 0) {
            current[existingIdx] = config
        } else {
            current.add(config)
        }
        persist(current)
        return current
    }

    fun remove(configId: String): List<RemoteStorageConfig> {
        val updated = load().filterNot { it.id == configId }
        persist(updated)
        return updated
    }

    fun getById(configId: String): RemoteStorageConfig? {
        cache[configId]?.let { return it }
        return load().firstOrNull { it.id == configId }
    }

    private fun persist(configs: List<RemoteStorageConfig>) {
        val array = JSONArray()
        configs.forEach { array.put(serializeConfig(it)) }
        val encrypted = encrypt(array.toString())
        prefs.edit { putString(KEY_STORAGES_ENC, encrypted) }
        updateCache(configs)
    }

    fun reorder(orderedIds: List<String>): List<RemoteStorageConfig> {
        val current = load()
        val byId = current.associateBy { it.id }
        val ordered = buildList {
            val seen = hashSetOf<String>()
            for (id in orderedIds) {
                val item = byId[id] ?: continue
                if (seen.add(id)) add(item)
            }
            for (item in current) {
                if (seen.add(item.id)) add(item)
            }
        }
        persist(ordered)
        return ordered
    }

    private fun updateCache(configs: List<RemoteStorageConfig>) {
        cache.clear()
        configs.forEach { cache[it.id] = it }
    }

    private fun serializeConfig(c: RemoteStorageConfig): JSONObject {
        val descriptor = registry.requireById(c.protocolId)
        return JSONObject().apply {
            put("id", c.id)
            put("name", c.name)
            put("protocolId", c.protocolId)
            put("options", descriptor.serializeErased(c.options))
        }
    }

    private fun parseConfig(obj: JSONObject): RemoteStorageConfig? {
        val id = obj.optString("id")
        val protocolId = obj.optString("protocolId")
        val optionsObj = obj.optJSONObject("options") ?: return null
        if (id.isBlank() || protocolId.isBlank()) return null

        val descriptor = registry.findById(protocolId) ?: return null
        val options = runCatching { descriptor.deserialize(optionsObj) }.getOrNull() ?: return null
        return RemoteStorageConfig(
            id = id,
            name = obj.optString("name"),
            protocolId = protocolId,
            options = options
        )
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let {
            return it
        }
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + cipherBytes.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = combined[0].toInt() and 0xFF
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }

    companion object {
        private const val PREFS_NAME = "ffm_remote_storages"
        private const val KEY_STORAGES_ENC = "storages_enc_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "ffm_remote_storage_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        private val cache = ConcurrentHashMap<String, RemoteStorageConfig>()

        fun cachedConfig(configId: String): RemoteStorageConfig? = cache[configId]
        fun allCachedConfigs(): Collection<RemoteStorageConfig> = cache.values
    }
}