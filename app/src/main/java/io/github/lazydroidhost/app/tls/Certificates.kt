package io.github.lazydroidhost.app.tls

import android.content.Context
import androidx.core.content.edit
import io.github.lazydroidhost.app.SecretBox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/** Where a certificate came from. [id] is its name in the API. */
enum class CertificateKind(val id: String, val title: String) {
    SELF_SIGNED("self-signed", "Self-signed, made on this phone"),
    PEM("pem", "Pasted certificate and key"),
    PKCS12("pkcs12", "Imported PKCS#12 file"),
}

/** A certificate for HTTPS. Several websites can use the same one. [id] stays when it's renewed, so all of them get the new one. */
class Certificate(
    val id: String,
    val name: String,
    val kind: CertificateKind,
    /** Null if this phone can no longer read the key. */
    val material: TlsMaterial?,
) {
    val expiresAt: Long? get() = material?.leaf?.notAfter?.time

    /** What needs a look, or null if all is well. */
    fun problem(now: Long = System.currentTimeMillis()): String? {
        val left = (expiresAt ?: return "This phone can't read the certificate \"$name\" anymore. Replace it.") - now
        val days = left / DAY_MS
        return when {
            left <= 0 -> "The certificate \"$name\" has expired. Replace it."
            days < WARN_DAYS -> "The certificate \"$name\" expires " + (if (days == 0L) "today" else if (days == 1L) "tomorrow" else "in $days days") + ". Replace it."
            else -> null
        }
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val WARN_DAYS = 14
    }
}

/** What is stored for one [Certificate]: the certificate as it is, because it's public, and its key encrypted. */
@Serializable
internal data class StoredCertificate(val id: String, val name: String, val kind: CertificateKind, val certificate: String, val key: String)

/** Turns certificates into text and back. Apart from [Certificates], so it can be tested without a phone. */
internal class CertificatesCodec(private val encrypt: (String) -> String, private val decrypt: (String) -> String?) {
    private val json = Json { ignoreUnknownKeys = true }

    fun stored(id: String, name: String, kind: CertificateKind, material: TlsMaterial) =
        StoredCertificate(id, name, kind, material.certificatePem(), encrypt(material.privateKeyPem()))

    fun read(stored: StoredCertificate) = Certificate(
        stored.id, stored.name, stored.kind,
        decrypt(stored.key)?.let { key -> runCatching { TlsMaterial.fromPem(stored.certificate + "\n" + key) }.getOrNull() },
    )

    fun encode(all: List<StoredCertificate>): String = json.encodeToString(all)
    fun decode(text: String): List<StoredCertificate> = runCatching { json.decodeFromString<List<StoredCertificate>>(text) }.getOrDefault(emptyList())
}

/** The certificates on this phone. Which website uses which one is in the settings. */
class Certificates(context: Context) {
    private val prefs = context.getSharedPreferences("certificates", Context.MODE_PRIVATE)
    private val codec = CertificatesCodec(SecretBox::encrypt, SecretBox::decrypt)
    private var stored = prefs.getString(ALL, null)?.let(codec::decode).orEmpty()
    private val _all = MutableStateFlow(stored.map(codec::read))
    val all: StateFlow<List<Certificate>> = _all.asStateFlow()

    operator fun get(id: String?): Certificate? = id?.let { wanted -> _all.value.firstOrNull { it.id == wanted } }

    /** Keeps a new one, and returns its ID. Fails if Android can't encrypt. */
    @Synchronized
    fun add(name: String, kind: CertificateKind, material: TlsMaterial): String {
        val id = UUID.randomUUID().toString().take(8)
        save(stored + codec.stored(id, freeName(name, stored.map { it.name }), kind, material))
        return id
    }

    /** Puts another one in the place of [id], for everything that uses it. */
    @Synchronized
    fun replace(id: String, kind: CertificateKind, material: TlsMaterial) =
        save(stored.map { if (it.id == id) codec.stored(id, it.name, kind, material) else it })

    @Synchronized
    fun rename(id: String, name: String) =
        save(stored.map { if (it.id == id) it.copy(name = freeName(name, stored.filter { one -> one.id != id }.map { one -> one.name })) else it })

    @Synchronized
    fun remove(id: String) = save(stored.filter { it.id != id })

    private fun save(all: List<StoredCertificate>) {
        prefs.edit { putString(ALL, codec.encode(all)) }
        val before = stored.associateWith { one -> _all.value.firstOrNull { it.id == one.id } }
        stored = all
        // Those that haven't changed stay the same objects, so nobody restarts anything because of them.
        _all.value = all.map { before[it] ?: codec.read(it) }
    }

    companion object {
        private const val ALL = "all"

        /** [wanted], or with a number if there is one with that name. */
        internal fun freeName(wanted: String, taken: List<String>): String {
            val name = wanted.trim().take(60).ifEmpty { "Certificate" }
            return (sequenceOf(name) + generateSequence(2) { it + 1 }.map { "$name $it" }).first { one -> taken.none { it.equals(one, ignoreCase = true) } }
        }
    }
}
