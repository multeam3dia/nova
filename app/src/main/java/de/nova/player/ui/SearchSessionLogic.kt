package de.nova.player.ui

import de.nova.player.core.Kind

/**
 * Rules for the search text and its results inside a main category. Pure, so
 * the category and text rules stay easy to test without Compose.
 */
internal object SearchSessionLogic {

    /** Tapping the category that is already active is not a category change. */
    fun changesCategory(current: Kind, picked: Kind): Boolean = current != picked

    /**
     * True when the shown results belong to the current field text and scope.
     * Other text or another scope never shows old covers.
     */
    fun showsResults(shownScope: Int?, shownText: String?, scope: Int, query: String): Boolean {
        val clean = query.trim()
        return clean.isNotEmpty() && shownScope == scope && shownText == clean
    }

    /** True when the field has text but no results for it exist yet. */
    fun needsSearch(shownScope: Int?, shownText: String?, scope: Int, query: String): Boolean {
        val clean = query.trim()
        return clean.isNotEmpty() && !showsResults(shownScope, shownText, scope, clean)
    }
}
