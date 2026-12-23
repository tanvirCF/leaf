package app.leaf.viewer.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import app.leaf.viewer.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

sealed interface UpdateState {
    /** Up to date, or still looking. */
    data object None : UpdateState
    class Ready(val versionName: String, val failed: Boolean = false) : UpdateState
    class Installing(val versionName: String) : UpdateState
}

/**
 * Finds new versions on GitHub Releases, downloads them, and hands them to Android to install.
 * Android refuses an update that isn't signed with the same key as the installed app.
 */
object Updater {
    private const val KEY_RELEASE = "release"
    private const val KEY_CHECKED_AT = "checkedAt"
    private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

    var state by mutableStateOf<UpdateState>(UpdateState.None)
        internal set

    private val mutex = Mutex()

    private fun prefs(context: Context) = context.getSharedPreferences("update", Context.MODE_PRIVATE)
    private fun apk(context: Context) = File(context.cacheDir, "update.apk")

    /** Looks for a newer version and downloads it. Being offline is not an error; the next start tries again. */
    suspend fun check(context: Context) {
        // Builds with another signing key can't be updated from GitHub.
        if (!BuildConfig.UPDATES || state != UpdateState.None) return
        val ready = mutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    findUpdate(context)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }
        if (ready != null && state == UpdateState.None) state = UpdateState.Ready(ready.versionName)
    }

    private fun findUpdate(context: Context): Release? {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_CHECKED_AT, 0) !in 0 until CHECK_INTERVAL_MS) {
            try {
                val text = ByteArrayOutputStream().also { download(Release.LATEST, it, limit = 4096) }.toString("UTF-8")
                if (Release.parse(text) != null) prefs.edit { putString(KEY_RELEASE, text).putLong(KEY_CHECKED_AT, now) }
            } catch (_: IOException) {
                // Offline: an update found earlier can still be installed.
            }
        }
        val file = apk(context)
        val release = prefs.getString(KEY_RELEASE, null)?.let(Release::parse)
        if (release == null || release.versionCode <= BuildConfig.VERSION_CODE) {
            file.delete()
            return null
        }
        if (release.matches(file)) return release
        val part = File(context.cacheDir, "update.part")
        try {
            part.outputStream().use { download(release.url, it, limit = release.size) }
            if (!release.matches(part) || !part.renameTo(file)) return null
        } finally {
            part.delete()
        }
        return release
    }

    private fun download(url: String, out: OutputStream, limit: Long) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            connection.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > limit) throw IOException("Larger than expected")
                    out.write(buffer, 0, n)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Android asks the user to confirm the first time; later updates can install without asking. */
    suspend fun install(context: Context) {
        val versionName = (state as? UpdateState.Ready)?.versionName ?: return
        state = UpdateState.Installing(versionName)
        try {
            withContext(Dispatchers.IO) { commit(context, apk(context)) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // For example, Android cleared the cache after the download.
            state = UpdateState.Ready(versionName, failed = true)
        }
    }

    private fun commit(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { installer.abandonSession(it.sessionId) }
        val params = SessionParams(SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("leaf.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // Mutable because Android adds the result to it; explicit, so only Leaf can receive it.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val result = PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags)
            session.commit(result.intentSender)
        }
    }

    internal fun onResult(status: Int) {
        val installing = state as? UpdateState.Installing ?: return
        if (status == PackageInstaller.STATUS_SUCCESS) return
        // Cancelling the system dialog isn't a failure; the update simply stays available.
        state = UpdateState.Ready(installing.versionName, failed = status != PackageInstaller.STATUS_FAILURE_ABORTED)
    }
}
