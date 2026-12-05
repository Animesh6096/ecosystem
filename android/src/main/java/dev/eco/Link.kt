package dev.eco

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

// Encrypted link to the Mac. Pure JVM so it runs in unit tests too. Protocol: see docs/PROTOCOL.md.

fun ByteArray.b64(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(this)
fun String.unb64(): ByteArray = Base64.getUrlDecoder().decode(this)
fun pub(s: String): PublicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(s.unb64()))
fun dh(a: PrivateKey, b: PublicKey): ByteArray = KeyAgreement.getInstance("ECDH").run { init(a); doPhase(b, true); generateSecret() }
fun hmac(k: ByteArray, d: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); doFinal(d) }
fun hkdf(ikm: ByteArray, salt: ByteArray, info: String) = SecretKeySpec(hmac(hmac(salt, ikm), info.toByteArray() + 1), "AES")
fun ecKey(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

class Link(host: String, port: Int, me: KeyPair, name: String, macPk: String, token: ByteArray?) : Closeable {
    private val s = Socket().apply { connect(InetSocketAddress(host, port), 5000); tcpNoDelay = true; soTimeout = 45_000 }
    private val i = DataInputStream(s.getInputStream().buffered())
    private val o = DataOutputStream(s.getOutputStream().buffered())
    private val tx: SecretKeySpec
    private val rx: SecretKeySpec
    private var nt = 0L
    private var nr = 0L

    init {
        val e = ecKey()
        val ch = JSONObject().put("name", name).put("pk", me.public.encoded.b64()).put("e", e.public.encoded.b64())
            .apply { if (token != null) put("pair", true) }.toString().toByteArray()
        write(ch)
        val sh = read()
        val h = JSONObject(String(sh))
        require(h.getString("pk") == macPk) { "Unknown Mac" }
        val se = pub(h.getString("e"))
        val ikm = dh(e.private, se) + dh(e.private, pub(macPk)) + dh(me.private, se) + (token ?: byteArrayOf())
        val salt = MessageDigest.getInstance("SHA-256").digest(ch + sh)
        tx = hkdf(ikm, salt, "c2s"); rx = hkdf(ikm, salt, "s2c")
    }

    private fun write(b: ByteArray) = synchronized(o) { o.writeInt(b.size); o.write(b); o.flush() }
    private fun read() = ByteArray(i.readInt().also { require(it in 1..(1 shl 26)) }).also(i::readFully)
    private fun gcm(mode: Int, k: SecretKeySpec, n: Long, d: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding")
        .run { init(mode, k, GCMParameterSpec(128, ByteBuffer.allocate(12).putLong(4, n).array())); doFinal(d) }

    fun send(m: JSONObject) = synchronized(o) { write(gcm(Cipher.ENCRYPT_MODE, tx, nt++, m.toString().toByteArray())) }
    fun recv() = JSONObject(String(gcm(Cipher.DECRYPT_MODE, rx, nr++, read())))
    val ip: String get() = s.localAddress.hostAddress ?: "" // phone's Wi-Fi address, for mirroring
    val macIp: String get() = s.inetAddress.hostAddress ?: "" // where the display socket goes
    override fun close() = s.close()
}
