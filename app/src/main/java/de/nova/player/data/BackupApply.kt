package de.nova.player.data

/**
 * Merges a backup into the current profile and applies its settings. Shared by
 * the backup file import and the transfer from the phone to the TV, so both
 * behave the same. Returns the short result text for the screen.
 */
suspend fun applyBackupToProfile(
    library: LibraryStore,
    store: SettingsStore,
    backup: LibraryBackup
): String {
    val (progress, watchlist) = library.importBackup(backup)
    val applied = backup.settings?.let { store.applyBackup(it) } ?: 0
    val settingsNote = if (applied > 0) " $applied Einstellungen übernommen." else ""
    return "Übernommen: $progress Fortschritte und $watchlist Titel in der " +
        "Favoritenliste (neuere Stände).$settingsNote"
}
