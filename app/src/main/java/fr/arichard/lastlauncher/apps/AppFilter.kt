package fr.arichard.lastlauncher.apps

/**
 * Parsed ADW/Nova `appfilter.xml`. Pure: no Android types, so unit tests can
 * feed it the same strings a pack ships in assets or `res/xml`.
 *
 * Lookup order for one launchable activity:
 * 1. calendar prefix for today's day of month
 * 2. exact `package/activity`
 * 3. package-only mapping (activity omitted in the filter)
 */
object AppFilter {

    data class Parsed(
        val byComponent: Map<String, String>,
        val byPackage: Map<String, String>,
        val calendarPrefixByComponent: Map<String, String>,
        val calendarPrefixByPackage: Map<String, String>,
        val iconBacks: List<String>,
        val iconMask: String?,
        val iconUpon: String?,
        val scale: Float,
    ) {
        val hasComposition: Boolean
            get() = iconBacks.isNotEmpty() || iconMask != null || iconUpon != null

        fun drawableName(packageName: String, activityName: String, dayOfMonth: Int): String? {
            val key = "$packageName/$activityName"
            calendarPrefixByComponent[key]?.let { return calendarDrawable(it, dayOfMonth) }
            calendarPrefixByPackage[packageName]?.let { return calendarDrawable(it, dayOfMonth) }
            byComponent[key]?.let { return it }
            return byPackage[packageName]
        }
    }

    fun parse(xml: String): Parsed {
        val builder = Builder()
        val cleaned = xml.replace(COMMENT, "")
        for (match in TAG.findAll(cleaned)) {
            val tag = match.groupValues[1].lowercase()
            val attrs = attrsOf(match.groupValues[2])
            builder.accept(tag, attrs)
        }
        return builder.build()
    }

    fun acceptXmlTag(builder: Builder, tag: String, attrs: Map<String, String>) {
        builder.accept(tag.lowercase(), attrs)
    }

    class Builder {
        private val byComponent = LinkedHashMap<String, String>()
        private val byPackage = LinkedHashMap<String, String>()
        private val calendarByComponent = LinkedHashMap<String, String>()
        private val calendarByPackage = LinkedHashMap<String, String>()
        private val iconBacks = ArrayList<String>()
        private var iconMask: String? = null
        private var iconUpon: String? = null
        private var scale = 1f

        fun accept(tag: String, attrs: Map<String, String>) {
            when (tag) {
                "item" -> {
                    val drawable = attrs["drawable"] ?: return
                    if (drawable.isEmpty()) return
                    val component = parseComponent(attrs["component"] ?: return) ?: return
                    if (component.second != null) {
                        byComponent["${component.first}/${component.second}"] = drawable
                    } else {
                        byPackage[component.first] = drawable
                    }
                }
                "calendar" -> {
                    val prefix = attrs["prefix"] ?: return
                    if (prefix.isEmpty()) return
                    val component = parseComponent(attrs["component"] ?: return) ?: return
                    if (component.second != null) {
                        calendarByComponent["${component.first}/${component.second}"] = prefix
                    } else {
                        calendarByPackage[component.first] = prefix
                    }
                }
                "iconback" -> {
                    attrs.entries
                        .filter { it.key.startsWith("img") }
                        .sortedBy { it.key.removePrefix("img").toIntOrNull() ?: Int.MAX_VALUE }
                        .map { it.value }
                        .filter { it.isNotEmpty() }
                        .forEach { iconBacks.add(it) }
                }
                "iconmask" -> iconMask = firstImg(attrs) ?: iconMask
                "iconupon" -> iconUpon = firstImg(attrs) ?: iconUpon
                "scale" -> attrs["factor"]?.toFloatOrNull()?.let { factor ->
                    if (factor > 0f) scale = factor.coerceIn(0.1f, 1.5f)
                }
            }
        }

        fun build(): Parsed = Parsed(
            byComponent = byComponent,
            byPackage = byPackage,
            calendarPrefixByComponent = calendarByComponent,
            calendarPrefixByPackage = calendarByPackage,
            iconBacks = iconBacks.distinct(),
            iconMask = iconMask,
            iconUpon = iconUpon,
            scale = scale,
        )
    }

    /** Unpadded day first (`cal_3`), then zero-padded (`cal_03`). */
    fun calendarDrawableNames(prefix: String, dayOfMonth: Int): List<String> {
        val day = dayOfMonth.coerceIn(1, 31)
        val plain = prefix + day
        val padded = prefix + day.toString().padStart(2, '0')
        return if (plain == padded) listOf(plain) else listOf(plain, padded)
    }

    fun calendarDrawable(prefix: String, dayOfMonth: Int): String =
        calendarDrawableNames(prefix, dayOfMonth).first()

    /**
     * `ComponentInfo{pkg/cls}`, `{pkg/cls}`, or `pkg/cls`. A leading `.` on the
     * activity is expanded with the package. Activity may be omitted.
     */
    fun parseComponent(raw: String): Pair<String, String?>? {
        var s = raw.trim()
        if (s.startsWith("ComponentInfo{") && s.endsWith("}")) {
            s = s.substring("ComponentInfo{".length, s.length - 1)
        } else if (s.startsWith("{") && s.endsWith("}")) {
            s = s.substring(1, s.length - 1)
        }
        if (s.isEmpty()) return null
        val slash = s.indexOf('/')
        if (slash < 0) return s to null
        val pkg = s.substring(0, slash)
        if (pkg.isEmpty()) return null
        var activity = s.substring(slash + 1)
        if (activity.startsWith(".")) activity = pkg + activity
        return pkg to activity.ifEmpty { null }
    }

    private fun firstImg(attrs: Map<String, String>): String? =
        attrs["img1"]?.takeIf { it.isNotEmpty() }
            ?: attrs.entries.firstOrNull { it.key.startsWith("img") && it.value.isNotEmpty() }?.value

    private fun attrsOf(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (match in ATTR.findAll(raw)) {
            out[match.groupValues[1]] = match.groupValues[2]
        }
        return out
    }

    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex(
        """<(item|calendar|iconback|iconmask|iconupon|scale)\b([^>]*)/?>""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val ATTR = Regex("""([A-Za-z_:][\w:.-]*)\s*=\s*"([^"]*)"""")
}
