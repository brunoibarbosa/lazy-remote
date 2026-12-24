package dev.lazyremote.client

/**
 * A permission that the user asks the app for with a button, after not having given it when Android asked.
 *
 * After some refusals Android answers by itself, without showing its question. From then on only its settings can give
 * the permission. What Android `explains` is what `shouldShowRequestPermissionRationale` says: true from the first
 * refusal on, until the one that Android takes as the last.
 */
class PermissionRequest(explainedBefore: Boolean? = null) {
    /** What Android explained just before the question that waits for an answer, or null without one. */
    var explainedBefore = explainedBefore
        private set

    /**
     * The user asked for it. Returns whether to ask Android, which refuses at once a second question while the first one
     * is open. That would look like the answer that it gives by itself.
     */
    fun begin(explains: Boolean): Boolean {
        if (explainedBefore != null) return false
        explainedBefore = explains
        return true
    }

    /**
     * Android answered. Returns whether only its settings can still give the permission that the user asked for. A
     * question that the user closes without an answer can't be told from one that didn't show, and leads there too.
     */
    fun end(granted: Boolean, explains: Boolean): Boolean {
        val before = explainedBefore ?: return false
        explainedBefore = null
        return !granted && !before && !explains
    }
}
