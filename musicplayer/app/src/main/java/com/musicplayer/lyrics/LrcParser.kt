package com.musicplayer.lyrics

import java.util.regex.Pattern

data class LyricLine(
    val timestamp: Long, // in milliseconds
    val text: String
)

data class LyricMetadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val author: String? = null,
    val length: String? = null
)

data class ParsedLyrics(
    val metadata: LyricMetadata,
    val lines: List<LyricLine>
)

object LrcParser {

    private val TIMESTAMP_PATTERN = Pattern.compile("\\[(\\d+):(\\d+)(?:\\.(\\d+))?\\]")
    private val METADATA_PATTERN = Pattern.compile("\\[([a-z]+):(.+)\\]", Pattern.CASE_INSENSITIVE)

    /**
     * Parse LRC format lyrics
     * Format: [mm:ss.xx]Line text
     * Metadata: [ar:Artist], [ti:Title], [al:Album], [au:Author], [length:MM:SS]
     */
    fun parse(lrcContent: String): ParsedLyrics? {
        if (lrcContent.isBlank()) return null

        val lines = lrcContent.lines()
        val lyricLines = mutableListOf<LyricLine>()
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var author: String? = null
        var length: String? = null

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            // Check for metadata
            val metaMatcher = METADATA_PATTERN.matcher(trimmed)
            if (metaMatcher.find()) {
                val key = metaMatcher.group(1)?.lowercase()
                val value = metaMatcher.group(2)
                when (key) {
                    "ti" -> title = value
                    "ar" -> artist = value
                    "al" -> album = value
                    "au" -> author = value
                    "length" -> length = value
                }
                continue
            }

            // Parse timestamp and text
            val timestampMatcher = TIMESTAMP_PATTERN.matcher(trimmed)
            if (timestampMatcher.find()) {
                val minutes = timestampMatcher.group(1)?.toIntOrNull() ?: 0
                val seconds = timestampMatcher.group(2)?.toIntOrNull() ?: 0
                val centiseconds = timestampMatcher.group(3)?.padEnd(2, '0')?.take(2)?.toIntOrNull() ?: 0

                val timestamp = (minutes * 60 * 1000) + (seconds * 1000) + (centiseconds * 10)

                // Text is everything after the timestamp
                val text = trimmed.substring(timestampMatcher.end()).trim()
                
                if (text.isNotEmpty()) {
                    lyricLines.add(LyricLine(timestamp.toLong(), text))
                }
            }
        }

        if (lyricLines.isEmpty()) return null

        // Sort by timestamp
        lyricLines.sortBy { it.timestamp }

        return ParsedLyrics(
            metadata = LyricMetadata(
                title = title,
                artist = artist,
                album = album,
                author = author,
                length = length
            ),
            lines = lyricLines
        )
    }

    /**
     * Find the current lyric line index based on playback position
     */
    fun findCurrentLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1

        // Find the last line with timestamp <= current position
        var currentIndex = -1
        for (i in lines.indices) {
            if (lines[i].timestamp <= positionMs) {
                currentIndex = i
            } else {
                break
            }
        }

        return currentIndex
    }

    /**
     * Get lyrics for a specific time range
     */
    fun getLyricsInRange(lines: List<LyricLine>, startMs: Long, endMs: Long): List<LyricLine> {
        return lines.filter { it.timestamp in startMs..endMs }
    }
}

