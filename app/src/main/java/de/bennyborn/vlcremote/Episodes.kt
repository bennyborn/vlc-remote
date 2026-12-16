package de.bennyborn.vlcremote

/** Pure logic around episodes in a folder – no Android dependencies, so it is unit-testable. */
object Episodes {

    private val VIDEO_EXTENSIONS = setOf(
        "mkv", "mp4", "m4v", "avi", "mov", "wmv", "webm", "ts", "m2ts", "mts",
        "mpg", "mpeg", "flv", "ogv", "3gp", "divx", "vob",
    )

    /**
     * Returns the file that is [step] places away from [current] in natural sort order,
     * or null if there is none (start/end of the folder, or [current] not found).
     * Considers video files plus files with the same extension as [current].
     */
    fun neighbor(fileNames: List<String>, current: String, step: Int): String? {
        val currentExt = extension(current)
        val episodes = fileNames
            .filter { val ext = extension(it); ext in VIDEO_EXTENSIONS || ext == currentExt }
            .sortedWith(NaturalOrder)
        val index = episodes.indexOfFirst { it.equals(current, ignoreCase = true) }
        if (index < 0) return null
        return episodes.getOrNull(index + step)
    }

    /** "Show.Name.S01E02.1080p.mkv" -> "Show Name S01E02 1080p", "Episode 2.mkv" -> "Episode 2". */
    fun displayTitle(fileName: String): String {
        var base = if ('.' in fileName) fileName.substringBeforeLast('.') else fileName
        if (' ' !in base) base = base.replace('.', ' ').replace('_', ' ')
        return base.replace(Regex("\\s+"), " ").trim()
    }

    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()
}

/** Sorts "Episode 2" before "Episode 10" (runs of digits are compared as numbers). */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isAsciiDigit() && b[j].isAsciiDigit()) {
                val startA = i
                while (i < a.length && a[i].isAsciiDigit()) i++
                val startB = j
                while (j < b.length && b[j].isAsciiDigit()) j++
                val numA = a.substring(startA, i).trimStart('0')
                val numB = b.substring(startB, j).trimStart('0')
                if (numA.length != numB.length) return numA.length - numB.length
                val byValue = numA.compareTo(numB)
                if (byValue != 0) return byValue
            } else {
                val byChar = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (byChar != 0) return byChar
                i++
                j++
            }
        }
        val byRest = (a.length - i) - (b.length - j)
        return if (byRest != 0) byRest else a.compareTo(b)
    }

    private fun Char.isAsciiDigit() = this in '0'..'9'
}

/** VLC volume: 0..512, where 256 = 100 % and 512 = 200 % (like the VLC slider). Steps snap to 5 % increments. */
object Volume {
    const val MAX_PERCENT = 200
    const val STEP_PERCENT = 5

    /** Number of steps for the system volume (volume keys, lock screen): 200 % / 5 % = 40. */
    const val STEPS = MAX_PERCENT / STEP_PERCENT

    fun toPercent(raw: Int): Int = (raw * 100 + 128) / 256

    fun fromPercent(percent: Int): Int = (percent * 256 + 50) / 100

    fun step(raw: Int, direction: Int): Int {
        val percent = toPercent(raw)
        val next = if (direction > 0) {
            (percent / STEP_PERCENT + 1) * STEP_PERCENT
        } else {
            ((percent + STEP_PERCENT - 1) / STEP_PERCENT - 1) * STEP_PERCENT
        }
        return fromPercent(next.coerceIn(0, MAX_PERCENT))
    }
}
