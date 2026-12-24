package de.nova.player.data

import java.io.File

/** Removes empty folders step by step below a fixed root folder. */
internal object FolderCleanup {
    /**
     * Deletes [start] and its parents while they are empty and below [root].
     * [root] itself is never removed. [isUsed] gets a path relative to [root]
     * with '/' separators and stops the walk when a folder still holds a file
     * that is not visible in the file system view.
     * Returns the number of deleted folders.
     */
    fun pruneEmpty(start: File?, root: File, isUsed: (String) -> Boolean = { false }): Int {
        val rootPath = root.absolutePath.trimEnd(File.separatorChar)
        var dir = start
        var deleted = 0
        while (dir != null) {
            val path = dir.absolutePath.trimEnd(File.separatorChar)
            if (path == rootPath || !path.startsWith("$rootPath${File.separatorChar}")) break
            val relative = path.removePrefix("$rootPath${File.separatorChar}")
                .replace(File.separatorChar, '/')
            if (relative.isEmpty() || isUsed(relative)) break
            if (!dir.isDirectory || dir.list()?.isEmpty() != true) break
            if (!dir.delete()) break
            deleted++
            dir = dir.parentFile
        }
        return deleted
    }
}
