package com.changescope.data

import com.changescope.analysis.Graphify
import com.changescope.domain.DeltaError
import com.changescope.domain.Snapshot
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Reads a GitHub zipball (one top-level folder, then the repository) into a [Snapshot] of supported source files.
 * Files are read into memory only; nothing is extracted to disk, so archive paths cannot escape the app sandbox.
 */
object SnapshotReader {
    const val MAX_FILE_BYTES = 400_000
    const val MAX_FILES = 4000
    const val MAX_TOTAL_BYTES = 60_000_000L
    const val MAX_EXTRA_BYTES = 3_000_000
    const val MAX_TEXT_TOTAL = 30_000_000L
    private const val BINARY_PROBE = 8000
    private val BINARY_EXT = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "ico", "pdf", "zip", "gz", "tgz", "jar", "class", "so", "dll", "exe", "bin", "woff", "woff2",
        "ttf", "otf", "eot", "mp3", "mp4", "mov", "wav", "ogg", "webm", "avi", "psd", "sqlite", "db", "keystore", "jks", "p12"
    )
    private val MANIFESTS = setOf("package.json", "package-lock.json", "pyproject.toml", "go.mod", "pom.xml", "Pipfile")
    private val EXCLUDED_DIRS = setOf(
        "node_modules", ".git", "dist", "build", "out", ".next", ".nuxt", "coverage", "vendor", "venv", ".venv", "env",
        "__pycache__", ".mypy_cache", ".pytest_cache", "site-packages", ".turbo", ".cache", "target", "bower_components", "migrations_data"
    )

    /** Dependency manifests and GitHub Actions workflows, kept beside the source for dependency and CI features. */
    fun isExtra(path: String): Boolean {
        val name = path.substringAfterLast('/')
        if (path.startsWith(".github/workflows/") && (name.endsWith(".yml") || name.endsWith(".yaml"))) return true
        if (path.split('/').dropLast(1).any { it in EXCLUDED_DIRS || it.startsWith(".") }) return false
        return name in MANIFESTS || (name.startsWith("requirements") && name.endsWith(".txt"))
    }

    fun isIncluded(path: String): Boolean {
        if (path.split('/').dropLast(1).any { it in EXCLUDED_DIRS || (it.startsWith(".") && it != ".github") }) return false
        return Graphify.isSupported(path)
    }

    /** A text file worth keeping when the whole repository's text is wanted: not vendored, not binary, not too large. */
    private fun isOtherText(path: String): Boolean {
        if (path.split('/').dropLast(1).any { it in EXCLUDED_DIRS || it == ".git" }) return false
        return path.substringAfterLast('.', "").lowercase() !in BINARY_EXT
    }

    /** Reads source files and manifests; with [allText] also every other text file, for the cherry-pick check's merges. */
    fun read(sha: String, input: InputStream, allText: Boolean = false): Snapshot {
        val files = linkedMapOf<String, String>()
        val extras = linkedMapOf<String, String>()
        val texts = linkedMapOf<String, String>()
        var textTotal = 0L
        var skipped = 0
        var total = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val path = entry.name.substringAfter('/')
                if (path.isEmpty() || path.contains("..")) continue
                if (isExtra(path)) {
                    val bytes = zip.readNBytesCompat(MAX_EXTRA_BYTES + 1)
                    if (bytes.size <= MAX_EXTRA_BYTES) extras[path] = String(bytes, Charsets.UTF_8)
                    continue
                }
                if (!isIncluded(path)) {
                    if (allText && isOtherText(path)) {
                        val bytes = zip.readNBytesCompat(MAX_FILE_BYTES + 1)
                        val binary = bytes.take(BINARY_PROBE).any { it == 0.toByte() }
                        if (!binary && bytes.size <= MAX_FILE_BYTES && textTotal + bytes.size <= MAX_TEXT_TOTAL) {
                            textTotal += bytes.size
                            texts[path] = String(bytes, Charsets.UTF_8)
                        }
                    }
                    continue
                }
                val bytes = zip.readNBytesCompat(MAX_FILE_BYTES + 1)
                total += bytes.size
                if (total > MAX_TOTAL_BYTES) throw DeltaError("This repository is larger than DELTA can analyse on a phone (60 MB of source).", "TOO_LARGE")
                if (bytes.size > MAX_FILE_BYTES || files.size >= MAX_FILES) { skipped++; continue }
                files[path] = String(bytes, Charsets.UTF_8)
            }
        }
        if (files.isEmpty()) throw DeltaError("No supported source files (Python, TypeScript, JavaScript, Java, Kotlin or Go) were found in this repository.", "NO_SOURCES")
        return Snapshot(sha, files, skipped, extras, texts)
    }

    private fun ZipInputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        while (out.size() < limit) {
            val n = read(buf, 0, minOf(buf.size, limit - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        // Drain the rest of an oversized entry so the stream stays aligned.
        if (out.size() >= limit) while (read(buf) >= 0) { }
        return out.toByteArray()
    }
}
