package io.github.lazydroidhost.app.stats

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.net.Inet6Address
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Turns the address of a visitor into a number that says nothing about it. [salt] is made once per install: the same
 * visitor gets the same number for as long as the app is installed, and a different one on every other phone.
 */
class VisitorIds(salt: ByteArray) {
    private val key = SecretKeySpec(salt, ALGORITHM)
    private val macs = object : ThreadLocal<Mac>() {
        override fun initialValue(): Mac = Mac.getInstance(ALGORITHM).apply { init(key) }
    }

    /** Null if [address] isn't an IP address. */
    fun of(address: String): Long? {
        // Only what can be an address, or Java would ask the DNS for it.
        if (address.length > 45 || !(isIpv4(address) || isIpv6(address))) return null
        val ip = runCatching { InetAddress.getByName(address.substringBefore('%')) }.getOrNull() ?: return null
        // With IPv6, one device changes the second half of its address all the time.
        val bytes = if (ip is Inet6Address) ip.address.copyOf(8) else ip.address
        return ByteBuffer.wrap(macs.get()!!.doFinal(bytes)).long
    }

    companion object {
        const val SALT_BYTES = 32
        private const val ALGORITHM = "HmacSHA256"
        private val GROUP = Regex("[0-9A-Fa-f]{1,4}")

        private fun isIpv4(text: String): Boolean {
            val parts = text.split('.')
            return parts.size == 4 && parts.all { part -> part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255 }
        }

        /** Also with the name of a network interface after it, such as fe80::1%wlan0. */
        private fun isIpv6(text: String): Boolean {
            if (text.endsWith('%')) return false
            // "::" stands for as many zeros as are missing, so it can only be there once.
            val sides = text.substringBefore('%').split("::")
            if (sides.size > 2) return false
            val groups = sides.withIndex().sumOf { (i, side) -> groups(side, isEnd = i == sides.lastIndex) ?: return false }
            return if (sides.size == 2) groups < 8 else groups == 8
        }

        /** How many of the eight groups are in [text], or null if something else is. An IPv4 address at the end takes up two. */
        private fun groups(text: String, isEnd: Boolean): Int? {
            if (text.isEmpty()) return 0
            val parts = text.split(':')
            val endsWithIpv4 = isEnd && isIpv4(parts.last())
            if (!(if (endsWithIpv4) parts.dropLast(1) else parts).all(GROUP::matches)) return null
            return parts.size + if (endsWithIpv4) 1 else 0
        }
    }
}

/**
 * Counts different visitors without a list of them (HyperLogLog). It only remembers how rare the rarest numbers were, so
 * nobody can get a visitor's number back out of it. Two sketches can be merged: whoever is in both counts once. Exact to
 * about 2%, and practically exact for less than a hundred visitors.
 */
@Serializable(with = SketchSerializer::class)
class Sketch {
    private var registers: ByteArray? = null

    fun add(id: Long) {
        val all = registers ?: ByteArray(SIZE).also { registers = it }
        val index = (id ushr (64 - BITS)).toInt()
        // The last bit keeps the count of zeros within bounds.
        val rank = (((id shl BITS) or (1L shl (BITS - 1))).countLeadingZeroBits() + 1).toByte()
        if (rank > all[index]) all[index] = rank
    }

    fun add(other: Sketch) {
        val theirs = other.registers ?: return
        val all = registers ?: ByteArray(SIZE).also { registers = it }
        for (i in theirs.indices) if (theirs[i] > all[i]) all[i] = theirs[i]
    }

    fun count(): Long {
        val all = registers ?: return 0
        val empty = all.count { it == 0.toByte() }
        val estimate = 0.7213 / (1 + 1.079 / SIZE) * SIZE * SIZE / all.sumOf { 2.0.pow(-it.toInt()) }
        return (if (estimate <= 2.5 * SIZE && empty > 0) SIZE * ln(SIZE.toDouble() / empty) else estimate).roundToLong()
    }

    /** A few visitors take up a few bytes, many at most 5.5 kB. */
    fun encode(): String {
        val all = registers ?: return ""
        val used = all.indices.filter { all[it] > 0 }
        val bytes = if (used.size * 3 < SIZE) {
            ByteBuffer.allocate(1 + used.size * 3).put(SPARSE).apply { used.forEach { putShort(it.toShort()).put(all[it]) } }.array()
        } else {
            byteArrayOf(DENSE) + all
        }
        return Base64.getEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        private const val BITS = 12
        private const val SIZE = 1 shl BITS
        private const val SPARSE: Byte = 0
        private const val DENSE: Byte = 1

        /** An unreadable one counts as empty: it's not worth losing the other numbers of that day. */
        fun decode(text: String): Sketch = Sketch().apply {
            if (text.isEmpty()) return@apply
            registers = runCatching {
                val bytes = ByteBuffer.wrap(Base64.getDecoder().decode(text))
                ByteArray(SIZE).also { all ->
                    if (bytes.get() == DENSE) bytes.get(all)
                    else while (bytes.hasRemaining()) all[bytes.short.toInt()] = bytes.get()
                }
            }.getOrNull()
        }
    }
}

object SketchSerializer : KSerializer<Sketch> {
    override val descriptor = PrimitiveSerialDescriptor("Sketch", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Sketch) = encoder.encodeString(value.encode())
    override fun deserialize(decoder: Decoder) = Sketch.decode(decoder.decodeString())
}
