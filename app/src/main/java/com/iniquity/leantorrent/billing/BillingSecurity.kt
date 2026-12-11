package com.iniquity.leantorrent.billing

import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

internal object BillingSecurity {

    private const val KEY_FACTORY_ALGORITHM = "RSA"
    private const val SIGNATURE_ALGORITHM = "SHA1withRSA"

    fun verifyPurchase(
        base64PublicKey: String,
        signedData: String,
        signature: String
    ): Boolean {
        if (base64PublicKey.isBlank() || signedData.isBlank() || signature.isBlank()) {
            return false
        }
        return runCatching {
            val publicKey = generatePublicKey(base64PublicKey)
            verify(publicKey, signedData, signature)
        }.getOrDefault(false)
    }

    private fun generatePublicKey(encodedPublicKey: String): PublicKey {
        val decodedKey = Base64.getDecoder().decode(encodedPublicKey.trim())
        val keyFactory = KeyFactory.getInstance(KEY_FACTORY_ALGORITHM)
        return keyFactory.generatePublic(X509EncodedKeySpec(decodedKey))
    }

    private fun verify(publicKey: PublicKey, signedData: String, signature: String): Boolean {
        val sigBytes = Base64.getDecoder().decode(signature.trim())
        val sig = Signature.getInstance(SIGNATURE_ALGORITHM)
        sig.initVerify(publicKey)
        sig.update(signedData.toByteArray(StandardCharsets.UTF_8))
        return sig.verify(sigBytes)
    }
}
