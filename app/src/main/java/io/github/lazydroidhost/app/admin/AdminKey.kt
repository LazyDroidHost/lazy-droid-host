package io.github.lazydroidhost.app.admin

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The key for the admin page and its API, for example `ldh-7k3m-...`. The app only keeps its hash.
 *
 * Without the letters that are easy to mix up, because people type it on another device. It has 120 random bits,
 * so there is nothing to guess: a plain SHA-256 is enough, and wrong tries don't have to be counted.
 */
object AdminKey {
    private const val LETTERS = "0123456789abcdefghjkmnpqrstvwxyz"
    private const val PREFIX = "ldh"
    private const val LENGTH = 24

    fun create(random: SecureRandom = SecureRandom()): String =
        (1..LENGTH).map { LETTERS[random.nextInt(LETTERS.length)] }.chunked(4)
            .joinToString("-", prefix = "$PREFIX-") { it.joinToString("") }

    /** Forgives what goes wrong when typing: capitals, spaces, missing dashes, and an O for a 0. */
    fun hash(key: String): String {
        val plain = key.lowercase().filter { it.isLetterOrDigit() }.removePrefix(PREFIX)
            .replace('o', '0').replace('i', '1').replace('l', '1')
        return MessageDigest.getInstance("SHA-256").digest(plain.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun matches(key: String, hash: String?): Boolean =
        hash != null && MessageDigest.isEqual(hash(key).toByteArray(), hash.toByteArray())
}
