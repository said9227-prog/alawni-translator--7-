package com.example.data.offline

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

object Sha256Verifier {

  fun computeSha256(file: File): String {
    require(file.exists() && file.isFile) { "Model file does not exist: ${file.absolutePath}" }
    file.inputStream().use { input ->
      return computeSha256(input)
    }
  }

  fun computeSha256(inputStream: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
      val bytesRead = inputStream.read(buffer)
      if (bytesRead <= 0) break
      digest.update(buffer, 0, bytesRead)
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
  }

  fun verifyFile(file: File, expectedSha256: String): Boolean {
    if (!file.exists() || !file.isFile || file.length() == 0L) return false
    if (expectedSha256.isBlank()) return true
    val actual = computeSha256(file)
    return actual.equals(expectedSha256.trim(), ignoreCase = true)
  }
}
