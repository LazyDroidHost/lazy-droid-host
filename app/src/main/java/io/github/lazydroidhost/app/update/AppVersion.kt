package io.github.lazydroidhost.app.update

/** A version such as `0.1.0-beta.10`, with or without a `v`. Ordered by the rules of semver.org. */
data class AppVersion(val numbers: List<Int>, val suffix: List<String> = emptyList()) : Comparable<AppVersion> {
    /** The release workflow publishes a version with a suffix as a pre-release. */
    val isTest get() = suffix.isNotEmpty()

    override fun compareTo(other: AppVersion): Int {
        for ((mine, theirs) in numbers.zip(other.numbers)) if (mine != theirs) return mine.compareTo(theirs)
        // 1.0.0 comes after 1.0.0-beta.
        if (!isTest || !other.isTest) return other.suffix.size.coerceAtMost(1) - suffix.size.coerceAtMost(1)
        for ((mine, theirs) in suffix.zip(other.suffix)) {
            if (mine == theirs) continue
            val number = mine.toLongOrNull()
            val otherNumber = theirs.toLongOrNull()
            return when {
                number != null && otherNumber != null -> number.compareTo(otherNumber)
                number != null -> -1
                otherNumber != null -> 1
                else -> mine.compareTo(theirs)
            }
        }
        return suffix.size - other.suffix.size
    }

    companion object {
        private val SHAPE = Regex("""v?(\d{1,9})\.(\d{1,9})\.(\d{1,9})(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?""")

        fun parse(text: String): AppVersion? {
            val (major, minor, patch, suffix) = SHAPE.matchEntire(text)?.destructured ?: return null
            return AppVersion(listOf(major, minor, patch).map(String::toInt), if (suffix.isEmpty()) emptyList() else suffix.split('.'))
        }
    }
}
