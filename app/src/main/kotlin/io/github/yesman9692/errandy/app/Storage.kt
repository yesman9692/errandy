package io.github.yesman9692.errandy.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import io.github.yesman9692.errandy.contracts.ChannelConfig
import io.github.yesman9692.errandy.contracts.ChannelKind
import io.github.yesman9692.errandy.contracts.SecretStore
import io.github.yesman9692.errandy.contracts.UrlChange
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 계약 [SecretStore]: 값마다 파일 하나(`[IV 길이][IV][AES-GCM 암호문]`), 키는 안드로이드 키스토어에만 있다.
 * 옛 폰비서 `SecureConfig`의 감싸는 방식. 못 풀면 예외 — 부르는 쪽(:auth)은 닫힌 쪽(401)으로 처리한다.
 */
class KeystoreSecretStore(private val dir: File, private val alias: String = "errandy.secrets.v1") : SecretStore {
    @Synchronized
    override fun put(name: String, value: ByteArray) {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = c.doFinal(value)
        dir.mkdirs()
        val f = file(name)
        val out = f.startWrite()
        try {
            out.write(c.iv.size)
            out.write(c.iv)
            out.write(sealed)
            f.finishWrite(out)
        } catch (e: Throwable) {
            f.failWrite(out)
            throw e
        }
    }

    @Synchronized
    override fun get(name: String): ByteArray? {
        val raw = try { file(name).readFully() } catch (_: FileNotFoundException) { return null }
        val ivLen = raw[0].toInt()
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 1, ivLen)) }
        return c.doFinal(raw, 1 + ivLen, raw.size - 1 - ivLen)
    }

    @Synchronized
    override fun delete(name: String) = file(name).delete()

    private fun file(name: String): AtomicFile {
        require(NAME.matches(name) && !name.startsWith(".")) { "비밀 이름 형식이 아닙니다" }
        return AtomicFile(File(dir, "$name.bin"))
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val TRANSFORM = "AES/GCM/NoPadding"
        val NAME = Regex("[A-Za-z0-9._-]{1,80}")
    }
}

/** 연결 설정·켜 둔 상태·마지막 주소 바뀜(비밀 아님). */
class PrefsConfigStore(context: Context) : ConfigStore {
    private val prefs = context.getSharedPreferences("errandy_app", Context.MODE_PRIVATE)

    override var config: ChannelConfig?
        get() {
            val kind = prefs.getString("kind", null)?.let { k -> ChannelKind.entries.firstOrNull { it.name == k } } ?: return null
            return ChannelConfig(kind, prefs.getInt("port", DEFAULT_PORT), prefs.getString("bind", null), prefs.getString("publicUrl", null), prefs.getString("secretRef", null))
        }
        set(v) {
            prefs.edit().apply {
                if (v == null) remove("kind") else {
                    putString("kind", v.kind.name); putInt("port", v.port)
                    putString("bind", v.bindAddress); putString("publicUrl", v.userPublicUrl); putString("secretRef", v.secretRef)
                }
            }.apply()
        }

    override var desiredOn: Boolean
        get() = prefs.getBoolean("on", false)
        set(v) { prefs.edit().putBoolean("on", v).apply() }

    var lastUrlChange: UrlChange?
        get() {
            val kind = prefs.getString("chg.kind", null)?.let { k -> ChannelKind.entries.firstOrNull { it.name == k } } ?: return null
            return UrlChange(kind, prefs.getString("chg.prev", "")!!, prefs.getString("chg.cur", "")!!, prefs.getLong("chg.at", 0))
        }
        set(v) {
            if (v == null) return
            prefs.edit().putString("chg.kind", v.kind.name).putString("chg.prev", v.previousUrl)
                .putString("chg.cur", v.currentUrl).putLong("chg.at", v.atMs).apply()
        }

    companion object { const val DEFAULT_PORT = 8765 }
}
