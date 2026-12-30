package io.github.lazydroidhost.app.tls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class CertificatesTest {
    private val codec = CertificatesCodec(encrypt = { it.reversed() }, decrypt = { it.reversed() })

    @Test fun `stores certificates, and never a readable key`() {
        val material = TlsMaterial.selfSigned(listOf("*.home.example.com", "192.0.2.5"))
        val text = codec.encode(listOf(codec.stored("c1", "Home", CertificateKind.PEM, material)))
        assertFalse(text.contains("PRIVATE KEY"))
        val read = codec.read(codec.decode(text).single())
        assertEquals(listOf("c1", "Home", CertificateKind.PEM), listOf(read.id, read.name, read.kind))
        assertEquals(material.sha256Fingerprint, read.material!!.sha256Fingerprint)
        assertEquals(material.privateKey, read.material!!.privateKey)
    }

    @Test fun `a certificate whose key is lost stays in the list and says so`() {
        val stored = codec.stored("c1", "Home", CertificateKind.PEM, TlsMaterial.selfSigned(listOf("localhost")))
        val read = CertificatesCodec({ it }, { null }).read(stored)
        assertNull(read.material)
        assertTrue(read.problem()!!.contains("can't read"))
        assertEquals(emptyList<StoredCertificate>(), codec.decode("[{broken"))
    }

    @Test fun `warns before a certificate expires`() {
        val now = 1_800_000_000_000
        fun problem(days: Int) = Certificate("c", "Home", CertificateKind.PEM, TlsMaterial.selfSigned(listOf("localhost"), validDays = 30, now = Date(now)))
            .problem(now + (30L - days) * 86_400_000 - 3_600_000)
        assertNull(problem(20))
        assertEquals("The certificate \"Home\" expires in 5 days. Replace it.", problem(5))
        assertEquals("The certificate \"Home\" expires tomorrow. Replace it.", problem(1))
        assertEquals("The certificate \"Home\" has expired. Replace it.", problem(-1))
    }

    @Test fun `keeps the names apart`() {
        assertEquals("Home", Certificates.freeName(" Home ", emptyList()))
        assertEquals("Home 3", Certificates.freeName("Home", listOf("home", "Home 2")))
        assertEquals("Certificate", Certificates.freeName("", emptyList()))
    }
}
