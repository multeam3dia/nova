package de.nova.player.data

import de.nova.player.core.Kind

/** Pure decisions for the offline start. Unit tests can check them without Android. */
object OfflineStartLogic {

    /** Without a start page after this time, Nova offers the offline mode. */
    const val SLOW_START_MS = 6_000L

    /**
     * True when Nova should offer the offline mode: no connection, a failed
     * start page, or a start page that is still missing after [SLOW_START_MS].
     * A loaded start page or a dismissed dialog never offers again.
     */
    fun shouldOffer(
        online: Boolean,
        elapsedMs: Long,
        failed: Boolean,
        loaded: Boolean,
        dismissed: Boolean
    ): Boolean {
        if (dismissed || loaded) return false
        return !online || failed || elapsedMs >= SLOW_START_MS
    }

    fun dialogTitle(online: Boolean, failed: Boolean): String = when {
        !online -> "Kein Netz"
        failed -> "Start nicht möglich"
        else -> "Verbindung ist langsam"
    }

    fun dialogText(): String =
        "Zum Offline-Modus wechseln? Du siehst deinen letzten Stand, " +
            "Weiterschauen, Merkliste und Downloads. " +
            "Sobald eine Verbindung da ist, wird im Hintergrund aktualisiert."

    /**
     * The kind whose saved home state is shown first: the first kind of the
     * chosen home order that has a snapshot, else any saved kind.
     */
    fun preferredSnapshotKind(available: Collection<Kind>, order: List<Kind>): Kind? =
        order.firstOrNull { it in available } ?: available.firstOrNull()

    /**
     * The saved file to play for a "Weiterschauen" entry while offline. Uses
     * the exact episode when it is saved and unfinished. A finished or missing
     * episode falls back to another saved episode of the same title.
     */
    fun offlineForContinue(
        entries: Collection<DownloadEntry>,
        entry: ProgressEntry,
        progress: Map<String, ProgressEntry>
    ): DownloadEntry? {
        if (entries.isEmpty()) return null
        val exact = entries.firstOrNull { it.key == entry.key }
        if (exact != null && progress[exact.key]?.finished != true) return exact
        if (exact != null) {
            DownloadLogic.nextOffline(entries, exact.key)?.let { return it }
        }
        val show = entry.showTitle.ifBlank { entry.title }.trim()
        val kind = LibraryStore.kindOf(entry.kind)
        val source = LibraryStore.sourceOf(entry.source)
        val same = entries
            .filter {
                it.kind == kind && it.source == source &&
                    it.showTitle.trim().equals(show, ignoreCase = true)
            }
            .sortedWith(
                compareBy<DownloadEntry> { if (it.season <= 0) Int.MAX_VALUE else it.season }
                    .thenBy { it.number }
            )
        return same.firstOrNull { progress[it.key]?.finished != true }
            ?: exact
            ?: same.firstOrNull()
    }
}
