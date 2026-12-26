package app.leaf.viewer.update

import java.io.File
import java.io.StringReader
import java.security.MessageDigest
import java.util.Properties

private const val REPOSITORY = "https://github.com/tanvirCF/leaf"

/** Describes the newest release. The release workflow publishes this file next to the APK. */
internal class Release(val versionCode: Int, val versionName: String, val size: Long, val sha256: String) {
    // Built from the version alone, so the file can't point the download somewhere else.
    val url get() = "$REPOSITORY/releases/download/v$versionName/Leaf-$versionName.apk"

    fun matches(file: File): Boolean = file.length() == size && sha256(file) == sha256

    companion object {
        // Up to 1.2.0 the app had another ID and read update.properties. Those copies can't install newer versions,
        // so releases no longer contain that file.
        const val LATEST = "$REPOSITORY/releases/latest/download/leaf.properties"
        private const val MAX_SIZE = 100L * 1024 * 1024
        private val version = Regex("\\d{1,4}\\.\\d{1,2}\\.\\d{1,2}")
        private val hash = Regex("[0-9a-f]{64}")

        /** Returns null if anything is missing or malformed. */
        fun parse(text: String): Release? {
            val p = try {
                Properties().apply { load(StringReader(text)) }
            } catch (_: IllegalArgumentException) {
                return null
            }
            return Release(
                versionCode = p.getProperty("versionCode")?.toIntOrNull() ?: return null,
                versionName = p.getProperty("versionName")?.takeIf(version::matches) ?: return null,
                size = p.getProperty("size")?.toLongOrNull()?.takeIf { it in 1..MAX_SIZE } ?: return null,
                sha256 = p.getProperty("sha256")?.takeIf(hash::matches) ?: return null,
            )
        }

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
