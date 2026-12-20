/*
 * Highlights.kt
 *
 * Copyright © 2026 VLC authors and VideoLAN
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation; either version 2 of the License, or (at your option)
 * any later version.
 */

package org.videolan.vlc.gui.video.highlights

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import java.io.File
import java.util.concurrent.TimeUnit

/** A highlight entry as written in the `.highlights.yaml` file. */
data class Highlight(
    val startMs: Long,
    /** `null` for a point, non null for a segment. */
    val endMs: Long?,
    val isSegment: Boolean
)

/** A highlight with its end time resolved (points use the next highlight start or the media duration). */
data class ResolvedHighlight(
    val startMs: Long,
    val endMs: Long,
    val isSegment: Boolean
)

/** A non overlapping time range used by the "play highlights only" mode. */
data class TimeRange(val startMs: Long, val endMs: Long)

object Highlights {
    private const val TAG = "VLC/Highlights"
    private const val HIGHLIGHTS_EXTENSION = ".highlights.yaml"
    private const val MAX_FILE_SIZE = 512 * 1024L
    private val VIDEO_EXTENSIONS = setOf("mp4", "mov", "mkv", "avi", "flv", "webm")
    private val TIMESTAMP_REGEX = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?$", RegexOption.IGNORE_CASE)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Parse a timestamp made of optional `h`, `m` and `s` parts, e.g. `1h1m1s`, `1m18s`, `2m`, `3s`.
     * Decimals are not supported.
     */
    fun parseTimestamp(raw: String): Long? {
        val value = raw.trim().trim('"', '\'').trim()
        if (value.isEmpty()) return null
        val match = TIMESTAMP_REGEX.matchEntire(value) ?: return null
        val h = match.groupValues[1]
        val m = match.groupValues[2]
        val s = match.groupValues[3]
        if (h.isEmpty() && m.isEmpty() && s.isEmpty()) return null
        return try {
            val hours = if (h.isEmpty()) 0L else h.toLong()
            val minutes = if (m.isEmpty()) 0L else m.toLong()
            val seconds = if (s.isEmpty()) 0L else s.toLong()
            val totalSeconds = Math.addExact(Math.addExact(Math.multiplyExact(hours, 3600L), Math.multiplyExact(minutes, 60L)), seconds)
            Math.multiplyExact(totalSeconds, 1000L)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Parse the highlights YAML document.
     *
     * @return the highlights sorted by start time, or `null` when the document is invalid
     * (bad version or missing `highlights` section). Invalid highlights are skipped individually.
     */
    fun parse(text: String): List<Highlight>? {
        val items = mutableListOf<Highlight>()
        var version: Int? = null
        var inHighlights = false
        var sawHighlights = false
        var currentActive = false
        var currentStart: Long? = null
        var currentEnd: Long? = null
        var currentInvalid = false

        fun flush() {
            if (!currentActive) return
            val start = currentStart
            val end = currentEnd
            if (!currentInvalid && start != null && (end == null || end > start)) {
                items.add(Highlight(start, end, end != null))
            }
            currentActive = false
            currentStart = null
            currentEnd = null
            currentInvalid = false
        }

        fun applyField(field: String) {
            val trimmed = field.trim()
            if (trimmed.isEmpty()) return
            val colon = trimmed.indexOf(':')
            if (colon <= 0) {
                currentInvalid = true
                return
            }
            val key = trimmed.substring(0, colon).trim().lowercase()
            val value = trimmed.substring(colon + 1).trim()
            when (key) {
                "start" -> {
                    val timestamp = parseTimestamp(value)
                    if (timestamp == null) currentInvalid = true else currentStart = timestamp
                }
                "end" -> {
                    val timestamp = parseTimestamp(value)
                    if (timestamp == null) currentInvalid = true else currentEnd = timestamp
                }
                else -> Unit
            }
        }

        for (rawLine in text.removePrefix("\uFEFF").lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (!inHighlights) {
                val lower = line.lowercase()
                if (lower.startsWith("version:")) {
                    val value = line.substringAfter(':').substringBefore('#').trim().trim('"', '\'')
                    version = value.toIntOrNull()
                } else if (lower == "highlights:" || lower.startsWith("highlights:")) {
                    inHighlights = true
                    sawHighlights = true
                }
                continue
            }
            if (line.startsWith("-")) {
                flush()
                currentActive = true
                val rest = line.substring(1).trim()
                if (rest.isNotEmpty()) applyField(rest)
            } else if (currentActive) {
                applyField(line)
            }
        }
        flush()
        if (version != 1 || !sawHighlights) return null
        return items.sortedBy { it.startMs }
    }

    /** Return the sibling `.highlights.yaml` file for a local video file path. */
    fun localFileFor(videoPath: String): File? {
        val path = videoPath.trim()
        if (path.isEmpty()) return null
        val file = File(path)
        val name = file.name
        if (name.isEmpty()) return null
        val parent = file.parentFile ?: return null
        val dotIndex = name.lastIndexOf('.')
        val baseName = if (dotIndex > 0) name.substring(0, dotIndex) else name
        return File(parent, baseName + HIGHLIGHTS_EXTENSION)
    }

    /**
     * Return the highlights URL for a http/https streaming media URL, or `null` when the URL
     * doesn't end with a supported video extension. Query parameters are kept, fragments dropped.
     */
    fun remoteUrlFor(videoUrl: String): String? {
        val withoutFragment = videoUrl.trim().substringBefore('#')
        val lower = withoutFragment.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val queryIndex = withoutFragment.indexOf('?')
        val base = if (queryIndex >= 0) withoutFragment.substring(0, queryIndex) else withoutFragment
        val query = if (queryIndex >= 0) withoutFragment.substring(queryIndex) else ""
        val schemeEnd = base.indexOf("://")
        if (schemeEnd < 0) return null
        val pathStart = base.indexOf('/', schemeEnd + 3)
        if (pathStart < 0) return null
        val path = base.substring(pathStart)
        val slash = path.lastIndexOf('/')
        if (slash < 0) return null
        val fileName = path.substring(slash + 1)
        val dotIndex = fileName.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == fileName.length - 1) return null
        val extension = fileName.substring(dotIndex + 1).lowercase()
        if (extension !in VIDEO_EXTENSIONS) return null
        val newName = fileName.substring(0, dotIndex) + HIGHLIGHTS_EXTENSION
        return base.substring(0, pathStart + slash + 1) + newName + query
    }

    /**
     * Resolve end times: a segment keeps its own end, a point ends at the next highlight start
     * (strictly after its own start) or at the media duration when there is none.
     */
    fun resolve(items: List<Highlight>, durationMs: Long): List<ResolvedHighlight> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.sortedBy { it.startMs }
        return sorted.mapIndexed { index, item ->
            val end = if (item.endMs != null) {
                item.endMs
            } else {
                val nextStart = sorted.asSequence().drop(index + 1)
                    .map { it.startMs }
                    .firstOrNull { it > item.startMs }
                nextStart ?: durationMs
            }
            ResolvedHighlight(item.startMs, end, item.isSegment)
        }.filter { it.endMs > it.startMs }
    }

    /** Build the deduplicated and merged ranges used by the highlights-only playback mode. */
    fun mergeRanges(items: List<Highlight>, durationMs: Long): List<TimeRange> {
        if (durationMs <= 0L || items.isEmpty()) return emptyList()
        val clamped = resolve(items, durationMs).mapNotNull { highlight ->
            val start = highlight.startMs.coerceAtLeast(0L)
            val end = highlight.endMs.coerceAtMost(durationMs)
            if (start < end) TimeRange(start, end) else null
        }.sortedBy { it.startMs }
        if (clamped.isEmpty()) return emptyList()
        val merged = ArrayList<TimeRange>()
        var current = clamped.first()
        for (i in 1 until clamped.size) {
            val next = clamped[i]
            if (next.startMs <= current.endMs) {
                if (next.endMs > current.endMs) current = TimeRange(current.startMs, next.endMs)
            } else {
                merged.add(current)
                current = next
            }
        }
        merged.add(current)
        return merged
    }

    suspend fun loadLocal(file: File): List<Highlight>? = withContext(Dispatchers.IO) {
        try {
            if (!file.exists() || !file.isFile || file.length() > MAX_FILE_SIZE) return@withContext null
            parse(file.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read highlights file ${file.name}", e)
            null
        }
    }

    suspend fun loadRemote(url: String): List<Highlight>? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(url).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body ?: return@withContext null
                val contentLength = body.contentLength()
                if (contentLength > MAX_FILE_SIZE) return@withContext null
                val source = body.source()
                val buffer = Buffer()
                var total = 0L
                while (true) {
                    val read = source.read(buffer, 8192)
                    if (read == -1L) break
                    total += read
                    if (total > MAX_FILE_SIZE) return@withContext null
                }
                parse(buffer.readUtf8())
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to fetch highlights from $url", e)
            null
        }
    }
}
