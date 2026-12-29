package de.nova.player.data

import android.app.Application
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A small error log in the app. It keeps the last entries in memory, saves an
 * uncaught crash to a file and hides links and tokens before it shares them.
 */
object Diagnose {

    private const val MAX_LINES = 1000
    private const val CRASH_FILE = "nova-crash.txt"

    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("dd.MM. HH:mm:ss", Locale.GERMANY)
    private var seq = 0L
    private var crashFile: File? = null
    private var lastCrash: String? = null
    private var installed = false

    private val linkPattern = Regex("""https?://\S+""")
    private val wwwPattern = Regex("""\bwww\.\S+""", RegexOption.IGNORE_CASE)
    private val secretPattern = Regex(
        """\b(?:bearer|token|password|passwort|secret|api[_-]?key|code)\s*[=:]?\s*\S+""",
        RegexOption.IGNORE_CASE
    )
    // A lowercase page slug is no secret. Tokens with upper case, digits
    // only or hex-like parts stay hidden.
    private val tokenPattern =
        Regex("""\b(?![a-z0-9-]*[g-z][a-z0-9-]*\b)[A-Za-z0-9_\-]{24,}\b""")

    /** Hooks into crashes once and names the file for the last crash. */
    fun init(app: Application) {
        crashFile = File(app.filesDir, CRASH_FILE)
        synchronized(this) {
            if (installed) return
            installed = true
            // A crash is shown on the next start and then removed. A crash from
            // before an app update is removed without showing it.
            val updatedAt = runCatching {
                app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            }.getOrDefault(0L)
            loadCrash(crashFile, updatedAt)
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val text = "${stamp()} Absturz in ${thread.name}\n" + scrub(
                    error.javaClass.simpleName + ": " + error.stackTraceToString()
                )
                logRaw("Absturz gespeichert")
                crashFile?.writeText(text)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun log(tag: String, message: String) {
        // Lines stay raw in memory. scrub() runs only for shared output.
        synchronized(this) {
            lines.addLast("${stampLocked()} $tag: $message")
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
    }

    fun record(tag: String, error: Throwable) {
        log(tag, "${error.javaClass.simpleName}: ${error.message.orEmpty()}")
    }

    fun record(tag: String, context: String, error: Throwable) {
        log(tag, "$context: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
    }

    /** All kept lines, with the last crash on top when there is one. */
    fun dump(): String {
        val crash = synchronized(this) { lastCrash }.orEmpty()
        val entries = synchronized(this) { lines.toList() }
        val body = entries.joinToString("\n")
        val text = listOf(crash, body).filter { it.isNotBlank() }.joinToString("\n\n")
        return if (text.isBlank()) "" else scrub(text)
    }

    fun hasCrash(): Boolean = synchronized(this) { lastCrash != null }

    fun clear() {
        synchronized(this) {
            lines.clear()
            lastCrash = null
        }
        runCatching { crashFile?.delete() }
    }

    internal fun loadCrash(file: File?, discardBefore: Long = 0L) {
        synchronized(this) { lastCrash = takeCrashFile(file, discardBefore) }
    }

    /**
     * Reads a saved crash once and deletes the file, so it is not repeated.
     * A crash older than [discardBefore] (the last app update) is dropped.
     */
    internal fun takeCrashFile(file: File?, discardBefore: Long = 0L): String? {
        val text = runCatching {
            file?.takeIf { it.isFile && it.lastModified() >= discardBefore }
                ?.readText()?.trim()
        }.getOrNull()
        runCatching { file?.delete() }
        return text?.takeIf { it.isNotBlank() }
    }

    private fun logRaw(message: String) {
        synchronized(this) {
            lines.addLast("${stampLocked()} $message")
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
    }

    private fun now(): String = synchronized(this) { time.format(Date()) }

    // Time and a running number show the exact order of events in one second.
    private fun stamp(): String = synchronized(this) { stampLocked() }

    private fun stampLocked(): String {
        seq += 1
        return "${time.format(Date())} #$seq"
    }

    /**
     * Replaces source names with neutral labels and removes links, common
     * secret fields and long token-like strings from a line, so the log can
     * be shared without private data or source names.
     */
    fun scrub(text: String): String {
        var out = TitleDiagnose.neutralizeSources(text)
        out = linkPattern.replace(out, "[Link]")
        out = wwwPattern.replace(out, "[Link]")
        out = secretPattern.replace(out, "[verborgen]")
        out = tokenPattern.replace(out, "[verborgen]")
        return out
    }
}
