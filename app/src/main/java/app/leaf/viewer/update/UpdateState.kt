package app.leaf.viewer.update

sealed interface UpdateState {
    /** Up to date, or still looking. */
    data object None : UpdateState
    class Ready(val versionName: String, val failed: Boolean = false) : UpdateState
    class Installing(val versionName: String) : UpdateState
}
