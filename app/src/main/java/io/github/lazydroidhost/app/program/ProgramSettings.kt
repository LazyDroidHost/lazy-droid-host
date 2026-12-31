package io.github.lazydroidhost.app.program

import io.github.lazydroidhost.app.deploy.RefusedException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.security.SecureRandom

/** One thing that a web app wants to know from the user, from the `settings` in its `ldh.json`. The program gets it as an environment variable. */
@Serializable
data class ProgramSetting(
    val name: String,
    val label: String = name,
    val help: String? = null,
    /** text, number, switch or choice */
    val type: String = TEXT,
    val choices: List<String> = emptyList(),
    val default: JsonPrimitive? = null,
    /** The web app doesn't start without it. */
    val required: Boolean = false,
    /** Never shown again once it's saved. */
    val secret: Boolean = false,
    /** The phone makes one up, so nobody has to. */
    val generate: Boolean = false,
) {
    val isSecret get() = secret || generate
    val fallback: String? get() = default?.takeIf { it !is JsonNull }?.content ?: if (type == SWITCH) "false" else null

    /** Why [text] can't be the value, or null if it can. */
    fun problem(text: String): String? = when {
        text.length > MAX_LENGTH -> "\"$label\" is too long."
        '\u0000' in text -> "\"$label\" has a character that can't be used."
        text.isEmpty() -> null
        type == NUMBER && !NUMBERS.matches(text) -> "\"$label\" has to be a number."
        type == SWITCH && text != "true" && text != "false" -> "\"$label\" has to be true or false."
        type == CHOICE && text !in choices -> "\"$label\" has to be ${choices.joinToString(" or ")}."
        else -> null
    }

    companion object {
        const val TEXT = "text"
        const val NUMBER = "number"
        const val SWITCH = "switch"
        const val CHOICE = "choice"
        private const val MAX_LENGTH = 10_000
        private val NUMBERS = Regex("-?[0-9]+(\\.[0-9]+)?")
        private val NAME = Regex("[A-Z][A-Z0-9_]{0,63}")

        /** These have a meaning for Android or come from LazyDroidHost. With some, a program would load foreign code. */
        private val TAKEN = setOf("PORT", "HOST", "HOME", "TMPDIR", "TZ", "PATH")
        private val TAKEN_STARTS = listOf("LDH_", "LD_", "ANDROID_")

        /** Throws [RefusedException] if a web app asks for something this version can't do. */
        fun check(settings: List<ProgramSetting>) {
            fun refuse(why: String): Nothing = throw RefusedException("\"settings\" in ${ProgramPackage.MANIFEST}: $why")
            if (settings.size > 50) refuse("more than 50.")
            settings.groupBy { it.name }.values.firstOrNull { it.size > 1 }?.let { refuse("${it.first().name} is there twice.") }
            for (setting in settings) {
                val name = setting.name
                if (!NAME.matches(name)) refuse("\"${name.take(80)}\" isn't a name like SMTP_HOST.")
                if (name in TAKEN || TAKEN_STARTS.any(name::startsWith)) refuse("$name has another meaning already.")
                if (setting.type !in setOf(TEXT, NUMBER, SWITCH, CHOICE)) refuse("$name has the type \"${setting.type.take(40)}\", which this version of LazyDroidHost doesn't know.")
                if ((setting.type == CHOICE) != setting.choices.any { it.isNotEmpty() } || "" in setting.choices) refuse("$name needs \"choices\" if, and only if, its type is \"choice\".")
                if (setting.isSecret && setting.type != TEXT) refuse("$name is secret, so its type has to be text.")
                if (setting.isSecret && setting.default != null) refuse("$name is secret, so it can't have a default that everybody can read.")
                setting.fallback?.let(setting::problem)?.let { refuse("the default of $name doesn't fit. $it") }
            }
        }
    }
}

/** The values for a program, by their names. Never shows them in a log. */
class Values(val byName: Map<String, String>) {
    override fun equals(other: Any?) = other is Values && other.byName == byName
    override fun hashCode() = byName.hashCode()
    override fun toString() = "Values(${byName.keys})"

    companion object { val NONE = Values(emptyMap()) }
}

/** Where [ProgramValues] keeps its texts. Apart from it, for the tests. */
interface ValueStorage {
    fun read(key: String): String?
    /** Deletes it if [text] is null. */
    fun write(key: String, text: String?)
    fun keys(): Set<String>
}

/**
 * What the user filled in for each web app, encrypted. It belongs to a website and the data in it (`SiteSettings.dataOf`): another
 * web app in the same place doesn't get to see it, and it's still there when the first one comes back.
 */
class ProgramValues(private val storage: ValueStorage) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _all = MutableStateFlow(
        storage.keys().mapNotNull { key ->
            // Unreadable after a reset of the Keystore. Then the user has to fill it in again.
            storage.read(key)?.let { text -> runCatching { json.decodeFromString<Map<String, String>>(text) }.getOrNull() }?.let { key to it }
        }.toMap(),
    )

    /** Changes with every value. What is in it is for this class. */
    val all: StateFlow<Map<String, Map<String, String>>> = _all.asStateFlow()

    private fun key(site: String, data: String) = "$site/$data"
    private fun saved(site: String, data: String) = _all.value[key(site, data)].orEmpty()

    /** What the program gets. */
    fun values(site: String, data: String, settings: List<ProgramSetting>): Values = saved(site, data).let { saved ->
        Values(settings.mapNotNull { one -> (saved[one.name] ?: one.fallback)?.takeIf { it.isNotEmpty() }?.let { one.name to it } }.toMap())
    }

    /** Those that a web app doesn't start without. */
    fun missing(site: String, data: String, settings: List<ProgramSetting>): List<ProgramSetting> =
        values(site, data, settings).byName.let { values -> settings.filter { (it.required || it.generate) && it.name !in values } }

    /** The names of those that somebody filled in, or the phone made up. */
    fun filled(site: String, data: String): Set<String> = saved(site, data).filterValues { it.isNotEmpty() }.keys

    /** Makes up what the phone can make up by itself. */
    @Synchronized
    fun generate(site: String, data: String, settings: List<ProgramSetting>) {
        val new = settings.filter { it.generate && saved(site, data)[it.name].isNullOrEmpty() }
        if (new.isNotEmpty()) save(site, data, new.associate { it.name to random() })
    }

    /** Saves [changes]. An empty text goes back to the default, or for one that the phone makes up, to a new one. */
    @Synchronized
    fun change(site: String, data: String, settings: List<ProgramSetting>, changes: Map<String, String>) {
        save(site, data, changes)
        generate(site, data, settings)
    }

    private fun save(site: String, data: String, changes: Map<String, String>) {
        val after = (saved(site, data) + changes).filterValues { it.isNotEmpty() }
        val key = key(site, data)
        storage.write(key, json.encodeToString(after))
        _all.value += key to after
    }

    /** When a website is removed. */
    @Synchronized
    fun forget(site: String) {
        val keys = storage.keys().filter { it.startsWith("$site/") }
        keys.forEach { storage.write(it, null) }
        _all.value -= keys.toSet()
    }

    /** 256 bits, as 64 letters and digits that no program stumbles over. */
    private fun random() = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
}
