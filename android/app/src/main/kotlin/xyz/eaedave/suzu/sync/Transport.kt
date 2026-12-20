package xyz.eaedave.suzu.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Response(val status: Int, val body: String)

/** One authorized request to the server; throws IOException when it cannot be reached. */
fun interface Transport {
  fun request(method: String, url: String, token: String, body: String?): Response
}

class HttpTransport(private val timeoutMs: Int = 20_000) : Transport {
  override fun request(method: String, url: String, token: String, body: String?): Response {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
      connection.requestMethod = method
      connection.connectTimeout = timeoutMs
      connection.readTimeout = timeoutMs
      connection.setRequestProperty("Authorization", "Bearer $token")
      if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toByteArray()) }
      }
      val status = connection.responseCode
      val stream = if (status >= 400) connection.errorStream else connection.inputStream
      return Response(status, stream?.use { it.readBytes().decodeToString() } ?: "")
    } finally {
      connection.disconnect()
    }
  }
}

/** Keeps the server token unreadable at rest. */
interface TokenCipher {
  fun encrypt(plain: String): String

  /** "" when the text cannot be read back (the key is gone after a reinstall): the token must be pasted again. */
  fun decrypt(stored: String): String

  companion object {
    /** For tests: no Android Keystore on the JVM. */
    val PLAIN = object : TokenCipher {
      override fun encrypt(plain: String) = plain
      override fun decrypt(stored: String) = stored
    }
  }
}

/** AES-GCM with a key that never leaves the Android Keystore; stored as base64(iv + ciphertext). */
object KeystoreCipher : TokenCipher {
  private const val ALIAS = "suzu.token"
  private const val TRANSFORMATION = "AES/GCM/NoPadding"

  private fun key(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    generator.init(
      KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .build(),
    )
    return generator.generateKey()
  }

  override fun encrypt(plain: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
    return Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
  }

  override fun decrypt(stored: String): String = try {
    val bytes = Base64.decode(stored, Base64.NO_WRAP)
    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }
    cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
  } catch (_: java.security.GeneralSecurityException) {
    ""
  } catch (_: IllegalArgumentException) {
    ""
  }
}
