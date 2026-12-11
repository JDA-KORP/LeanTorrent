package com.iniquity.leantorrent.billing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class BillingSecurityTest {

    @Test
    fun verifyPurchase_acceptsValidRsaSignatureAndRejectsTampering() {
        val keyGen = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val keyPair = keyGen.generateKeyPair()
        val publicKeyBase64 = Base64.getEncoder().encodeToString(keyPair.public.encoded)

        val payload = """{"orderId":"GPA.1234","productId":"leantorrent_pro","purchaseState":0}"""
        val sig = Signature.getInstance("SHA1withRSA").apply {
            initSign(keyPair.private)
            update(payload.toByteArray(StandardCharsets.UTF_8))
        }
        val signatureBase64 = Base64.getEncoder().encodeToString(sig.sign())

        assertTrue(BillingSecurity.verifyPurchase(publicKeyBase64, payload, signatureBase64))
        assertFalse(BillingSecurity.verifyPurchase(publicKeyBase64, "$payload ", signatureBase64))
        assertFalse(BillingSecurity.verifyPurchase("", payload, signatureBase64))
    }
}
