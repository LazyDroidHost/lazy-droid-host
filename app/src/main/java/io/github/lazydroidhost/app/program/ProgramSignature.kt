package io.github.lazydroidhost.app.program

import io.github.lazydroidhost.app.deploy.RefusedException
import io.github.lazydroidhost.app.deploy.Repo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * The `ldh-app.zip.sig` next to a web app, which `ldh sign` makes. It proves that the package comes from whoever has the
 * private key. Whether that's the right one, only the comparison with the one before can tell: see `Deployer`.
 */
object ProgramSignature {
    @Serializable
    private data class Content(
        /** The public key, as X.509 in Base64. An ECDSA key on the curve P-256, which all Android versions know. */
        val key: String,
        val signature: String,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * What is signed. With the repository and the tag, so nobody can offer the package of another repository, or an old one
     * as if it were new. On a git server, the tag is what the commit message calls the version. `webapp.go` of ldh has the same.
     */
    fun message(repo: Repo, tag: String, sha256: String) = "LazyDroidHost web app 1\n${repo.path.lowercase()}\n$tag\n${sha256.lowercase()}\n"

    /** The fingerprint of the key that signed the package. Throws [RefusedException] if the signature doesn't fit. */
    fun signer(text: String, repo: Repo, tag: String, sha256: String): String {
        val key: ByteArray
        val valid = try {
            val content = json.decodeFromString<Content>(text)
            key = Base64.getDecoder().decode(content.key)
            val public = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(key)) as ECPublicKey
            if (public.params.curve.field.fieldSize != 256) throw RefusedException("Its signature needs a key on the curve P-256.")
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(public)
                update(message(repo, tag, sha256).toByteArray())
                verify(Base64.getDecoder().decode(content.signature))
            }
        } catch (e: RefusedException) {
            throw e
        } catch (_: Exception) {
            throw RefusedException("Its signature can't be read.")
        }
        if (!valid) throw RefusedException("Its signature is for another file, repository or version.")
        return MessageDigest.getInstance("SHA-256").digest(key).joinToString("") { "%02x".format(it) }
    }
}
