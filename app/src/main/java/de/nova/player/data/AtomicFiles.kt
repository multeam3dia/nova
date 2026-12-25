package de.nova.player.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Writes small text files in one step, so a crash never leaves a half file. */
object AtomicFiles {

    /**
     * Writes [text] to a temp file in the same folder, then renames it to
     * [file]. When writing fails, the old file stays intact.
     */
    fun write(file: File, text: String) {
        val folder = file.absoluteFile.parentFile
            ?: throw IOException("Kein Ordner für ${file.name}")
        if (!folder.exists() && !folder.mkdirs()) {
            throw IOException("Ordner fehlt: ${folder.name}")
        }
        val temp = File(folder, file.name + ".tmp")
        try {
            FileOutputStream(temp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!temp.renameTo(file)) {
                // Some file systems do not replace the target with rename.
                if (file.exists() && !file.delete()) {
                    throw IOException("Umbenennen fehlgeschlagen: ${file.name}")
                }
                if (!temp.renameTo(file)) {
                    throw IOException("Umbenennen fehlgeschlagen: ${file.name}")
                }
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }
}
