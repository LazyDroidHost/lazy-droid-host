package io.github.lazydroidhost.app.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminKeyTest {
    @Test fun `makes keys that are long, different and easy to type`() {
        val key = AdminKey.create()
        assertTrue(key, Regex("ldh(-[0-9abcdefghjkmnpqrstvwxyz]{4}){6}").matches(key))
        assertNotEquals(key, AdminKey.create())
    }

    @Test fun `opens with the right key only`() {
        val hash = AdminKey.hash("ldh-7k30-1bcd-efgh-jkmn-pqrs-tvwx")
        listOf("ldh-7k30-1bcd-efgh-jkmn-pqrs-tvwx", "7k301bcdefghjkmnpqrstvwx", " LDH 7K3O IBCD EFGH JKMN PQRS TVWX ", "ldh-7k30-lbcd-efgh-jkmn-pqrs-tvwx")
            .forEach { assertTrue(it, AdminKey.matches(it, hash)) }
        listOf("", "ldh", "ldh-7k30-1bcd-efgh-jkmn-pqrs-tvwy", "7k30", hash).forEach { assertFalse(it, AdminKey.matches(it, hash)) }
    }

    @Test fun `opens with nothing while there is no key`() {
        listOf("", "null", AdminKey.hash("")).forEach { assertFalse(AdminKey.matches(it, null)) }
    }

    @Test fun `the hash never changes, or all keys would stop working`() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", AdminKey.hash("ldh-abc"))
    }
}
