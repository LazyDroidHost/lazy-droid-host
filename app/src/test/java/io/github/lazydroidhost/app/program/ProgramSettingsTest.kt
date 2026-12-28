package io.github.lazydroidhost.app.program

import io.github.lazydroidhost.app.deploy.RefusedException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgramSettingsTest {
    private fun read(text: String) = Json.decodeFromString<List<ProgramSetting>>(text).also(ProgramSetting::check)
    private fun refusal(text: String) = assertThrows(RefusedException::class.java) { read(text) }.message!!

    private val stored = mutableMapOf<String, String>()
    private val storage = object : ValueStorage {
        override fun read(key: String) = stored[key]
        override fun write(key: String, text: String?) { if (text == null) stored.remove(key) else stored[key] = text }
        override fun keys() = stored.keys.toSet()
    }
    private val values = ProgramValues(storage)
    private val settings = read(
        """[{"name":"MAIL","label":"Your address","required":true},{"name":"PORT_OUT","type":"number","default":587},{"name":"OPEN","type":"switch"},
            {"name":"LOOK","type":"choice","choices":["light","dark"],"default":"dark"},{"name":"KEY","generate":true},{"name":"PASSWORD","secret":true}]""",
    )

    @Test fun `refuses what a phone can't ask or a program must not change`() {
        // Used in cli/webapp_test.go too.
        assertTrue("isn't a name" in refusal("""[{"name":"smtp"}]"""))
        for (name in listOf("PORT", "HOME", "LD_PRELOAD", "LDH_DATA", "PATH")) assertTrue(name, "another meaning" in refusal("""[{"name":"$name"}]"""))
        assertTrue("twice" in refusal("""[{"name":"A"},{"name":"A"}]"""))
        assertTrue("doesn't know" in refusal("""[{"name":"A","type":"date"}]"""))
        assertTrue("choices" in refusal("""[{"name":"A","type":"choice"}]"""))
        assertTrue("choices" in refusal("""[{"name":"A","choices":["a"]}]"""))
        assertTrue("everybody can read" in refusal("""[{"name":"A","secret":true,"default":"1234"}]"""))
        assertTrue("default of A" in refusal("""[{"name":"A","type":"number","default":"ten"}]"""))
    }

    @Test fun `checks what is typed`() {
        fun problem(name: String, text: String) = settings.first { it.name == name }.problem(text)
        for ((name, text) in listOf("PORT_OUT" to "-1.5", "OPEN" to "true", "LOOK" to "light", "MAIL" to "anything = ok", "MAIL" to "")) assertNull(problem(name, text))
        for ((name, text) in listOf("PORT_OUT" to "1e5", "OPEN" to "on", "LOOK" to "red", "MAIL" to "a\u0000b", "MAIL" to "a".repeat(10_001))) assertTrue(name, problem(name, text) != null)
        assertTrue("Your address" in problem("MAIL", "\u0000")!!)
    }

    @Test fun `a program gets the defaults and what was filled in`() {
        assertEquals(listOf("MAIL", "KEY"), values.missing("a1", "me/app", settings).map { it.name })
        values.change("a1", "me/app", settings, mapOf("MAIL" to "me@example.com", "PORT_OUT" to "25"))
        assertTrue(values.missing("a1", "Me/App", settings).isEmpty())
        val given = values.values("a1", "me/app", settings).byName
        assertEquals(mapOf("MAIL" to "me@example.com", "PORT_OUT" to "25", "OPEN" to "false", "LOOK" to "dark"), given - "KEY")
        assertTrue(given.getValue("KEY").matches(Regex("[0-9a-f]{64}")))
        assertEquals(setOf("MAIL", "PORT_OUT", "KEY"), values.filled("a1", "me/app"))
        // It's still there after a restart, and the made-up one stays the same.
        assertEquals(given, ProgramValues(storage).apply { generate("a1", "me/app", settings) }.values("a1", "me/app", settings).byName)
        values.change("a1", "me/app", settings, mapOf("PORT_OUT" to "", "KEY" to ""))
        val after = values.values("a1", "me/app", settings).byName
        assertEquals("587", after["PORT_OUT"])
        assertNotEquals(given["KEY"], after["KEY"])
    }

    @Test fun `another web app doesn't see them, and they go with the website`() {
        values.change("a1", "me/app", settings, mapOf("MAIL" to "me@example.com"))
        values.change("a1", "me/other", settings, mapOf("MAIL" to "you@example.com"))
        values.change("b2", "me/app", settings, mapOf("MAIL" to "them@example.com"))
        assertEquals("me@example.com", values.values("a1", "me/app", settings).byName["MAIL"])
        values.forget("a1")
        assertEquals(setOf("b2/me/app"), stored.keys)
        assertNull(values.values("a1", "me/other", settings).byName["MAIL"])
    }

    @Test fun `asks again if the Keystore was reset`() {
        values.change("a1", "me/app", settings, mapOf("MAIL" to "me@example.com"))
        val reset = ProgramValues(object : ValueStorage by storage { override fun read(key: String) = null })
        assertEquals(listOf("MAIL", "KEY"), reset.missing("a1", "me/app", settings).map { it.name })
    }

    @Test fun `no log can show a value`() {
        assertFalse("hidden" in Values(mapOf("A" to "hidden")).toString())
        assertFalse("hidden" in ProgramWish.Run(ProgramTarget(1, "v1", "v1", "me/app", Values(mapOf("A" to "hidden")))).toString())
    }
}
