package de.nova.player.data

import android.app.Application
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A small error log in the app. It keeps the last entries in memory, saves an
 * uncaught crash to a file and hides links and tokens before it stores them.
 */
object Diagnose {

    private const val MAX_LINES = 1000
    private const val CRASH_FILE = "nova-crash.txt"

    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("dd.MM. HH:mm:ss", Locale.GERMANY)
    private var seq = 0L
    private var crashFile: File? = null
    private var installed = false

    /** Hooks into crashes once and names the file for the last crash. */
    fun init(app: Application) {
        crashFile = File(app.filesDir, CRASH_FILE)
        synchronized(this) {
            if (installed) return
            installed = true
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
        synchronized(this) {
            lines.addLast("${stampLocked()} $tag: ${scrub(message)}")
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
        val crash = runCatching {
            crashFile?.takeIf { it.exists() }?.readText()?.trim()
        }.getOrNull().orEmpty()
        val entries = synchronized(this) { lines.toList() }
        val body = entries.joinToString("\n")
        return listOf(crash, body).filter { it.isNotBlank() }.joinToString("\n\n")
    }

    fun hasCrash(): Boolean = runCatching {
        crashFile?.exists() == true
    }.getOrDefault(false)

    fun clear() {
        synchronized(this) { lines.clear() }
        runCatching { crashFile?.delete() }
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
     * Removes links, common secret fields and long token-like strings from a
     * line, so the log can be shared without private data.
     */
    fun scrub(text: String): String {
        var out = Regex("""https?://\S+""").replace(text, "[Link]")
        out = Regex("""\bwww\.\S+""", RegexOption.IGNORE_CASE).replace(out, "[Link]")
        out = Regex(
            """\b(?:bearer|token|password|passwort|secret|api[_-]?key|code)\s*[=:]?\s*\S+""",
            RegexOption.IGNORE_CASE
        ).replace(out, "[verborgen]")
        // A lowercase page slug is no secret. Tokens with upper case, digits
        // only or hex-like parts stay hidden.
        out = Regex("""\b(?![a-z0-9-]*[g-z][a-z0-9-]*\b)[A-Za-z0-9_\-]{24,}\b""")
            .replace(out, "[verborgen]")
        return out
    }
}
