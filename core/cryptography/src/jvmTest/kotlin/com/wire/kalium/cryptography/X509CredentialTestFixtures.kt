/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see http://www.gnu.org/licenses/.
 */

package com.wire.kalium.cryptography

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Base64

@Suppress("UNUSED_PARAMETER")
internal class X509TestAcmeHooks(
    private val certificateAuthority: X509TestCertificateAuthority
) : PkiEnvironmentHooks {
    private var nonce = 0
    private lateinit var identifiers: JsonArray
    private var notBefore: JsonElement? = null
    private var notAfter: JsonElement? = null
    private lateinit var leafCertificatePem: String

    override suspend fun httpRequest(
        method: PkiHttpMethod,
        url: String,
        headers: List<PkiHttpHeader>,
        body: ByteArray
    ): PkiHttpResponse = when {
        method == PkiHttpMethod.GET && url == DIRECTORY_URL -> jsonResponse(
            buildJsonObject {
                put("newNonce", NEW_NONCE_URL)
                put("newAccount", NEW_ACCOUNT_URL)
                put("newOrder", NEW_ORDER_URL)
                put("revokeCert", REVOKE_CERT_URL)
            }
        )

        method == PkiHttpMethod.HEAD && url == NEW_NONCE_URL -> emptyResponse()
        method == PkiHttpMethod.POST && url == NEW_ACCOUNT_URL -> jsonResponse(
            buildJsonObject {
                put("status", "valid")
                put("orders", ACCOUNT_ORDERS_URL)
            }
        )

        method == PkiHttpMethod.POST && url == NEW_ORDER_URL -> {
            val payload = decodeJwsPayload(body)
            identifiers = payload.getValue("identifiers").jsonArray
            notBefore = payload["notBefore"]
            notAfter = payload["notAfter"]
            jsonResponse(orderResponse("pending"))
        }

        method == PkiHttpMethod.POST && url == DEVICE_AUTHORIZATION_URL ->
            jsonResponse(authorizationResponse("wireapp-device", DPOP_CHALLENGE_URL, "wire-dpop-01", DPOP_TARGET))

        method == PkiHttpMethod.POST && url == USER_AUTHORIZATION_URL ->
            jsonResponse(authorizationResponse("wireapp-user", OIDC_CHALLENGE_URL, "wire-oidc-01", OIDC_TARGET))

        method == PkiHttpMethod.POST && url == DPOP_CHALLENGE_URL ->
            jsonResponse(challengeResponse("wire-dpop-01", DPOP_CHALLENGE_URL, DPOP_TARGET, "valid"))

        method == PkiHttpMethod.POST && url == OIDC_CHALLENGE_URL ->
            jsonResponse(challengeResponse("wire-oidc-01", OIDC_CHALLENGE_URL, OIDC_TARGET, "valid"))

        method == PkiHttpMethod.POST && url == FINALIZE_URL -> {
            val csr = decodeJwsPayload(body).getValue("csr").jsonPrimitive.content
            leafCertificatePem = certificateAuthority.issueCertificate(Base64.getUrlDecoder().decode(csr))
            jsonResponse(orderResponse("valid", certificateUrl = CERTIFICATE_URL))
        }

        method == PkiHttpMethod.POST && url == CERTIFICATE_URL -> response(leafCertificatePem.encodeToByteArray())
        else -> error("Unexpected ACME request: $method $url")
    }

    override suspend fun authenticate(idp: String, keyAuth: String, acmeAud: String): String = "id-token"

    override suspend fun getBackendNonce(): String = "YmFja2VuZC1ub25jZS0x"

    override suspend fun fetchBackendAccessToken(dpop: String): String = "access-token"

    private fun authorizationResponse(
        identifierType: String,
        challengeUrl: String,
        challengeType: String,
        target: String
    ): JsonObject = buildJsonObject {
        put("status", "pending")
        put("expires", FAR_FUTURE)
        put("identifier", identifiers.single { it.jsonObject.getValue("type").jsonPrimitive.content == identifierType })
        put("challenges", buildJsonArray {
            add(challengeResponse(challengeType, challengeUrl, target, "pending"))
        })
    }

    private fun challengeResponse(type: String, url: String, target: String, status: String): JsonObject =
        buildJsonObject {
            put("type", type)
            put("url", url)
            put("status", status)
            put("token", CHALLENGE_TOKEN)
            put("target", target)
        }

    private fun orderResponse(status: String, certificateUrl: String? = null): JsonObject = buildJsonObject {
        put("status", status)
        put("expires", FAR_FUTURE)
        put("finalize", FINALIZE_URL)
        put("identifiers", identifiers)
        put("authorizations", buildJsonArray {
            add(JsonPrimitive(DEVICE_AUTHORIZATION_URL))
            add(JsonPrimitive(USER_AUTHORIZATION_URL))
        })
        notBefore?.let { put("notBefore", it) }
        notAfter?.let { put("notAfter", it) }
        certificateUrl?.let { put("certificate", it) }
    }

    private fun decodeJwsPayload(body: ByteArray): JsonObject {
        val jws = Json.parseToJsonElement(body.decodeToString()).jsonObject
        val payload = Base64.getUrlDecoder().decode(jws.getValue("payload").jsonPrimitive.content)
        return Json.parseToJsonElement(payload.decodeToString()).jsonObject
    }

    private fun jsonResponse(body: JsonObject): PkiHttpResponse = response(body.toString().encodeToByteArray())

    private fun emptyResponse(): PkiHttpResponse = response(byteArrayOf())

    private fun response(body: ByteArray): PkiHttpResponse = PkiHttpResponse(
        status = 200.toUShort(),
        headers = listOf(PkiHttpHeader("replay-nonce", "nonce-${nonce++}")),
        body = body
    )

    companion object {
        private const val BASE_URL = "https://acme.test"
        const val DIRECTORY_URL = "$BASE_URL/directory"
        private const val NEW_NONCE_URL = "$BASE_URL/new-nonce"
        private const val NEW_ACCOUNT_URL = "$BASE_URL/new-account"
        private const val NEW_ORDER_URL = "$BASE_URL/new-order"
        private const val REVOKE_CERT_URL = "$BASE_URL/revoke-cert"
        private const val ACCOUNT_ORDERS_URL = "$BASE_URL/account/test/orders"
        private const val DEVICE_AUTHORIZATION_URL = "$BASE_URL/authz/device"
        private const val USER_AUTHORIZATION_URL = "$BASE_URL/authz/user"
        private const val DPOP_CHALLENGE_URL = "$BASE_URL/challenge/dpop"
        private const val OIDC_CHALLENGE_URL = "$BASE_URL/challenge/oidc"
        private const val FINALIZE_URL = "$BASE_URL/order/test/finalize"
        private const val CERTIFICATE_URL = "$BASE_URL/certificate/test"
        private const val DPOP_TARGET = "https://wire.test/clients/fb4b58152e20/access-token"
        private const val OIDC_TARGET = "https://idp.test/authorize"
        private const val CHALLENGE_TOKEN = "MDEyMzQ1Njc4OWFiY2RlZg"
        private const val FAR_FUTURE = "2999-01-01T00:00:00Z"
    }
}

/** A throwaway P-256 CA built on the JDK: a self-signed root that signs the leaf certificates core-crypto requests. */
internal class X509TestCertificateAuthority {
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val rootSubject = Der.name("CN" to "Kalium Test Root", "O" to "Wire Test")
    private val rootKeyInfo = keyPair.public.encoded
    private val rootCertificate: X509Certificate
    private lateinit var issuedKeyInfo: ByteArray

    val rootPem: String
        get() = rootCertificate.toPem()

    val externalSenderKey: ByteArray
        get() = rootKeyInfo.toCoreCryptoPublicKey(UNCOMPRESSED_P256_KEY_SIZE)

    init {
        val now = Instant.now()
        rootCertificate = sign(
            serial = BigInteger.ONE,
            notBefore = now.minus(1, ChronoUnit.DAYS),
            notAfter = now.plus(365, ChronoUnit.DAYS),
            subject = rootSubject,
            subjectKeyInfo = rootKeyInfo,
            extensions = listOf(
                Der.extension(BASIC_CONSTRAINTS, critical = true, Der.sequence(Der.boolean(true))),
                Der.extension(KEY_USAGE, critical = true, Der.keyUsage(KEY_CERT_SIGN or CRL_SIGN)),
                Der.extension(SUBJECT_KEY_IDENTIFIER, critical = false, Der.octetString(keyIdentifier(rootKeyInfo))),
                authorityKeyIdentifier(),
            )
        )
    }

    fun issuedPublicKeyBytes(expectedSize: Int): ByteArray =
        issuedKeyInfo.toCoreCryptoPublicKey(expectedSize)

    fun issueCertificate(csrDer: ByteArray): String {
        // CertificationRequest ::= SEQUENCE { info SEQUENCE { version, subject, subjectPKInfo, [0] attributes }, ... }
        val requestInfo = Der.read(csrDer).children()[0].children()
        issuedKeyInfo = requestInfo[2].encoded
        val requestedExtensions = requestInfo.getOrNull(3)?.children().orEmpty()
            .map { it.children() }
            .singleOrNull { it[0].encoded.contentEquals(Der.oid(EXTENSION_REQUEST)) }
            ?.let { it[1].children().single().children() }
            .orEmpty()
            .filter { extension -> GENERATED_LEAF_EXTENSIONS.none { extension.children()[0].encoded.contentEquals(Der.oid(it)) } }
            .map { it.encoded }
        val now = Instant.now()
        val certificate = sign(
            serial = BigInteger.TWO,
            notBefore = now.minus(1, ChronoUnit.MINUTES),
            notAfter = now.plus(1, ChronoUnit.DAYS),
            subject = Der.name("O" to "wire.test", "CN" to "Alice Smith"),
            subjectKeyInfo = issuedKeyInfo,
            extensions = listOf(
                Der.extension(BASIC_CONSTRAINTS, critical = true, Der.sequence()),
                Der.extension(KEY_USAGE, critical = true, Der.keyUsage(DIGITAL_SIGNATURE)),
                Der.extension(SUBJECT_KEY_IDENTIFIER, critical = false, Der.octetString(keyIdentifier(issuedKeyInfo))),
                authorityKeyIdentifier(),
            ) + requestedExtensions
        )
        return certificate.toPem()
    }

    @Suppress("LongParameterList")
    private fun sign(
        serial: BigInteger,
        notBefore: Instant,
        notAfter: Instant,
        subject: ByteArray,
        subjectKeyInfo: ByteArray,
        extensions: List<ByteArray>
    ): X509Certificate {
        val algorithm = Der.sequence(Der.oid(ECDSA_WITH_SHA256))
        val toBeSigned = Der.sequence(
            Der.explicit(0, Der.integer(BigInteger.TWO)),
            Der.integer(serial),
            algorithm,
            rootSubject,
            Der.sequence(Der.utcTime(notBefore), Der.utcTime(notAfter)),
            subject,
            subjectKeyInfo,
            Der.explicit(3, Der.sequence(*extensions.toTypedArray())),
        )
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(keyPair.private)
            update(toBeSigned)
            sign()
        }
        val der = Der.sequence(toBeSigned, algorithm, Der.bitString(signature))
        return (CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate)
            .also { it.verify(keyPair.public) }
    }

    private fun authorityKeyIdentifier(): ByteArray = Der.extension(
        AUTHORITY_KEY_IDENTIFIER,
        critical = false,
        Der.sequence(Der.tlv(CONTEXT_PRIMITIVE_0, keyIdentifier(rootKeyInfo)))
    )

    private fun X509Certificate.toPem(): String =
        "-----BEGIN CERTIFICATE-----\n" +
            Base64.getMimeEncoder(PEM_LINE_LENGTH, "\n".toByteArray()).encodeToString(encoded) +
            "\n-----END CERTIFICATE-----\n"

    private companion object {
        const val UNCOMPRESSED_P256_KEY_SIZE = 65
        const val PEM_LINE_LENGTH = 64
        const val CONTEXT_PRIMITIVE_0 = 0x80
        const val DIGITAL_SIGNATURE = 0x80
        const val KEY_CERT_SIGN = 0x04
        const val CRL_SIGN = 0x02
        const val ECDSA_WITH_SHA256 = "1.2.840.10045.4.3.2"
        const val EXTENSION_REQUEST = "1.2.840.113549.1.9.14"
        const val SUBJECT_KEY_IDENTIFIER = "2.5.29.14"
        const val KEY_USAGE = "2.5.29.15"
        const val BASIC_CONSTRAINTS = "2.5.29.19"
        const val AUTHORITY_KEY_IDENTIFIER = "2.5.29.35"
        val GENERATED_LEAF_EXTENSIONS = listOf(BASIC_CONSTRAINTS, KEY_USAGE, SUBJECT_KEY_IDENTIFIER, AUTHORITY_KEY_IDENTIFIER)
    }
}

/** RFC 5280 key identifier: the SHA-1 of the subjectPublicKey bits. */
private fun keyIdentifier(subjectKeyInfo: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-1").digest(subjectKeyInfo.subjectPublicKey())

/** The BIT STRING contents of a SubjectPublicKeyInfo, without the unused-bits byte. For EC keys this is the point. */
private fun ByteArray.subjectPublicKey(): ByteArray = Der.read(this).children()[1].content.drop(1).toByteArray()

private fun ByteArray.toCoreCryptoPublicKey(expectedSize: Int): ByteArray {
    val uncompressedKey = subjectPublicKey()
    check(uncompressedKey.first() == UNCOMPRESSED_POINT) { "Expected an uncompressed EC point" }
    return when (expectedSize) {
        uncompressedKey.size -> uncompressedKey
        uncompressedKey.size - 1 -> uncompressedKey.copyOfRange(1, uncompressedKey.size)
        else -> error("Unsupported Core Crypto EC public key size: $expectedSize")
    }
}

private const val UNCOMPRESSED_POINT: Byte = 0x04

/** Just enough DER to read a PKCS#10 request and write an X.509 certificate. */
@Suppress("MagicNumber")
private object Der {
    class Node(val tag: Int, val content: ByteArray, val encoded: ByteArray) {
        fun children(): List<Node> = buildList {
            var offset = 0
            while (offset < content.size) add(read(content, offset).also { offset += it.encoded.size })
        }
    }

    fun read(bytes: ByteArray, offset: Int = 0): Node {
        val tag = bytes[offset].toInt() and 0xFF
        var length = bytes[offset + 1].toInt() and 0xFF
        var header = 2
        if (length >= 0x80) {
            val lengthBytes = length and 0x7F
            length = (0 until lengthBytes).fold(0) { acc, i -> (acc shl 8) or (bytes[offset + 2 + i].toInt() and 0xFF) }
            header += lengthBytes
        }
        return Node(
            tag = tag,
            content = bytes.copyOfRange(offset + header, offset + header + length),
            encoded = bytes.copyOfRange(offset, offset + header + length)
        )
    }

    fun tlv(tag: Int, content: ByteArray): ByteArray = byteArrayOf(tag.toByte()) + length(content.size) + content

    private fun length(size: Int): ByteArray = when {
        size < 0x80 -> byteArrayOf(size.toByte())
        else -> {
            val bytes = BigInteger.valueOf(size.toLong()).toByteArray().dropWhile { it == 0.toByte() }
            byteArrayOf((0x80 or bytes.size).toByte()) + bytes
        }
    }

    fun sequence(vararg items: ByteArray): ByteArray = tlv(0x30, items.fold(byteArrayOf()) { acc, item -> acc + item })
    fun set(vararg items: ByteArray): ByteArray = tlv(0x31, items.fold(byteArrayOf()) { acc, item -> acc + item })
    fun explicit(tagNumber: Int, content: ByteArray): ByteArray = tlv(0xA0 or tagNumber, content)
    fun boolean(value: Boolean): ByteArray = tlv(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0))
    fun integer(value: BigInteger): ByteArray = tlv(0x02, value.toByteArray())
    fun bitString(bits: ByteArray, unusedBits: Int = 0): ByteArray = tlv(0x03, byteArrayOf(unusedBits.toByte()) + bits)
    fun octetString(value: ByteArray): ByteArray = tlv(0x04, value)
    fun utf8String(value: String): ByteArray = tlv(0x0C, value.encodeToByteArray())
    fun utcTime(instant: Instant): ByteArray =
        tlv(0x17, DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'").withZone(ZoneOffset.UTC).format(instant).encodeToByteArray())

    /** A KeyUsage BIT STRING for usages that fit in its first byte, with trailing zero bits trimmed as DER requires. */
    fun keyUsage(firstByte: Int): ByteArray = bitString(byteArrayOf(firstByte.toByte()), Integer.numberOfTrailingZeros(firstByte))

    fun extension(oid: String, critical: Boolean, value: ByteArray): ByteArray =
        if (critical) sequence(oid(oid), boolean(true), octetString(value)) else sequence(oid(oid), octetString(value))

    /** A distinguished name, one attribute per RDN, in the given order. */
    fun name(vararg attributes: Pair<String, String>): ByteArray = sequence(
        *attributes.map { (type, value) -> set(sequence(oid(NAME_ATTRIBUTES.getValue(type)), utf8String(value))) }.toTypedArray()
    )

    fun oid(dotted: String): ByteArray {
        val arcs = dotted.split('.').map { it.toLong() }
        val body = (listOf(arcs[0] * 40 + arcs[1]) + arcs.drop(2)).flatMap { arc ->
            var remaining = arc
            val groups = mutableListOf((remaining and 0x7F).toByte())
            remaining = remaining shr 7
            while (remaining > 0) {
                groups.add(0, ((remaining and 0x7F) or 0x80).toByte())
                remaining = remaining shr 7
            }
            groups
        }
        return tlv(0x06, body.toByteArray())
    }

    private val NAME_ATTRIBUTES = mapOf("CN" to "2.5.4.3", "O" to "2.5.4.10")
}
