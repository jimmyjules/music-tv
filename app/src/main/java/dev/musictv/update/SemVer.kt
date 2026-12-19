package dev.musictv.update

/**
 * Minimal semantic-version parser/comparator (MAJOR.MINOR.PATCH[-pre][+build]).
 * A leading "v" is ignored. Missing parts count as 0. A pre-release (e.g. "0.1.0-dev")
 * sorts before the plain release ("0.1.0"), as in semver.org.
 */
data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList(),
) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int {
        compareValues(major, other.major).let { if (it != 0) return it }
        compareValues(minor, other.minor).let { if (it != 0) return it }
        compareValues(patch, other.patch).let { if (it != 0) return it }
        if (preRelease.isEmpty() && other.preRelease.isEmpty()) return 0
        if (preRelease.isEmpty()) return 1
        if (other.preRelease.isEmpty()) return -1
        for (i in 0 until minOf(preRelease.size, other.preRelease.size)) {
            val a = preRelease[i]
            val b = other.preRelease[i]
            val an = a.toIntOrNull()
            val bn = b.toIntOrNull()
            val c = when {
                an != null && bn != null -> an.compareTo(bn)
                an != null -> -1
                bn != null -> 1
                else -> a.compareTo(b)
            }
            if (c != 0) return c
        }
        return preRelease.size.compareTo(other.preRelease.size)
    }

    override fun toString(): String =
        "$major.$minor.$patch" + if (preRelease.isEmpty()) "" else "-" + preRelease.joinToString(".")

    companion object {
        private val REGEX = Regex("""^[vV]?(\d+)(?:\.(\d+))?(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?(?:\+.*)?$""")

        fun parse(text: String): SemVer? {
            val m = REGEX.matchEntire(text.trim()) ?: return null
            val (ma, mi, pa, pre) = m.destructured
            return SemVer(
                major = ma.toInt(),
                minor = mi.toIntOrNull() ?: 0,
                patch = pa.toIntOrNull() ?: 0,
                preRelease = if (pre.isEmpty()) emptyList() else pre.split('.'),
            )
        }

        /** true when [remote] is strictly newer than [current]. Unparseable versions never count as newer. */
        fun isNewer(remote: String, current: String): Boolean {
            val r = parse(remote) ?: return false
            val c = parse(current) ?: return true
            return r > c
        }
    }
}
