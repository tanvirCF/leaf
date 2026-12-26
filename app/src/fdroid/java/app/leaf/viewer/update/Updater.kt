package app.leaf.viewer.update

import android.content.Context

/** Does nothing: F-Droid installs the updates. The github flavor has the real one. */
@Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
object Updater {
    val state: UpdateState = UpdateState.None

    suspend fun check(context: Context) = Unit
    suspend fun install(context: Context) = Unit
}
