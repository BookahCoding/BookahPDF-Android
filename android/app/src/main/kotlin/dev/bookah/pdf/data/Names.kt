package dev.bookah.pdf.data

/** File names that are safe on the phone and on Nextcloud. */
object Names {
    private const val MAX_BYTES = 200        // both allow 255 bytes; a number such as " (12)" must still fit
    private val forbidden = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    /** A name another app gave: no folders, no characters a file system refuses, ends in ".pdf", not longer than the limit in bytes. */
    fun safe(raw: String?): String {
        var stem = raw.orEmpty().replace(forbidden, "_").trim()
        if (stem.endsWith(".pdf", ignoreCase = true)) stem = stem.dropLast(4)
        stem = stem.trimStart('.').trimEnd('.', ' ')
        while (stem.toByteArray().size > MAX_BYTES) stem = stem.dropLast(if (stem.last().isLowSurrogate()) 2 else 1)
        return stem.trim().ifEmpty { "Document" } + ".pdf"
    }

    /** "a.pdf", "a (1).pdf", "a (2).pdf"... */
    fun numbered(name: String, n: Int): String = if (n == 0) name else name.removeSuffix(".pdf") + " ($n).pdf"
}
