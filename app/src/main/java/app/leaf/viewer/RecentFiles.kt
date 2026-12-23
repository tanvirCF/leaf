package app.leaf.viewer

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import app.leaf.viewer.doc.DocKind
import app.leaf.viewer.doc.Place
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class RecentFile(val uri: Uri, val name: String, val size: Long?, val kind: DocKind, val openedAt: Long, val place: Place? = null)

/** Files the user has opened, newest first. Only files Leaf can reopen later are kept. */
class RecentFiles(private val context: Context) {
    private val prefs = context.getSharedPreferences("recent", Context.MODE_PRIVATE)

    fun load(): List<RecentFile> = try {
        val array = JSONArray(prefs.getString(KEY, "[]"))
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            RecentFile(
                o.getString("uri").toUri(), o.getString("name"), if (o.has("size")) o.getLong("size") else null,
                DocKind.entries.firstOrNull { it.name == o.getString("kind") } ?: DocKind.Text, o.getLong("openedAt"),
                if (o.has("page")) Place(o.getInt("page"), o.getDouble("offset").toFloat()) else null,
            )
        }
    } catch (_: JSONException) {
        emptyList()
    }

    fun add(file: RecentFile): List<RecentFile> {
        if (!keepAccess(file.uri)) return load()
        val (same, others) = load().partition { it.uri == file.uri }
        val all = listOf(file.copy(place = same.firstOrNull()?.place)) + others
        all.drop(LIMIT).forEach { releaseAccess(it.uri) }
        return save(all.take(LIMIT))
    }

    /** Remembers where the reader stopped, for files on the list. */
    fun setPlace(uri: Uri, place: Place): List<RecentFile> {
        val files = load()
        if (files.none { it.uri == uri && it.place != place }) return files
        return save(files.map { if (it.uri == uri) it.copy(place = place) else it })
    }

    fun remove(uri: Uri): List<RecentFile> {
        releaseAccess(uri)
        return save(load().filter { it.uri != uri })
    }

    private fun save(files: List<RecentFile>): List<RecentFile> {
        val array = JSONArray()
        for (f in files) {
            array.put(
                JSONObject().put("uri", f.uri.toString()).put("name", f.name).putOpt("size", f.size)
                    .put("kind", f.kind.name).put("openedAt", f.openedAt)
                    .putOpt("page", f.place?.page).putOpt("offset", f.place?.offset?.toDouble()),
            )
        }
        prefs.edit { putString(KEY, array.toString()) }
        return files
    }

    /** Files from the picker can be reopened later; files handed over by another app usually can't. */
    private fun keepAccess(uri: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (_: SecurityException) {
        context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    }

    private fun releaseAccess(uri: Uri) {
        try {
            context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Access was already gone.
        }
    }

    private companion object {
        const val KEY = "files"
        const val LIMIT = 30
    }
}
