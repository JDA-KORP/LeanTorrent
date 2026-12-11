package com.iniquity.leantorrent.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object BillingManager {

    const val PRO_PRODUCT_ID = "leantorrent_pro"

    // Set your Google Play Console Base64-encoded RSA public key here for production builds.
    private const val PLAY_LICENSE_KEY_BASE64 = ""

    @Volatile
    private var initialized = false

    private lateinit var billingClient: BillingClient

    @Volatile
    private var proProductDetails: ProductDetails? = null

    private val _isPro = MutableStateFlow(false)
    val isPro: StateFlow<Boolean> = _isPro.asStateFlow()

    private val _proPrice = MutableStateFlow<String?>(null)
    val proPrice: StateFlow<String?> = _proPrice.asStateFlow()

    private val _billingError = MutableStateFlow<String?>(null)
    val billingError: StateFlow<String?> = _billingError.asStateFlow()

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchases?.forEach { handlePurchase(it) }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> Unit
            else -> {
                _billingError.value = billingResult.debugMessage.ifBlank { "Purchase failed" }
            }
        }
    }

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        val appContext = context.applicationContext
        billingClient = BillingClient.newBuilder(appContext)
            .setListener(purchasesUpdatedListener)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .build()
            )
            .build()
        initialized = true
        connectAndQuery()
    }

    fun launchPurchaseFlow(activity: Activity) {
        if (!initialized) {
            initialize(activity.applicationContext)
        }
        val details = proProductDetails
        if (details == null) {
            connectAndQuery()
            _billingError.value = "Play Store product details unavailable"
            return
        }
        val productDetailsParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productDetailsParams))
            .build()
        billingClient.launchBillingFlow(activity, flowParams)
    }

    fun clearError() {
        _billingError.value = null
    }

    private fun connectAndQuery() {
        if (!initialized) return
        if (billingClient.isReady) {
            queryProductDetails()
            queryExistingPurchases()
            return
        }
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    queryProductDetails()
                    queryExistingPurchases()
                }
            }

            override fun onBillingServiceDisconnected() = Unit
        })
    }

    private fun queryProductDetails() {
        val productList = listOf(
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(PRO_PRODUCT_ID)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        )
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()

        billingClient.queryProductDetailsAsync(params) { billingResult, queryProductDetailsResult ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                val details = queryProductDetailsResult.productDetailsList
                    .firstOrNull { it.productId == PRO_PRODUCT_ID }
                proProductDetails = details
                _proPrice.value = details?.oneTimePurchaseOfferDetails?.formattedPrice
            }
        }
    }

    private fun queryExistingPurchases() {
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()

        billingClient.queryPurchasesAsync(params) { billingResult, purchases ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                var verifiedPro = false
                for (purchase in purchases) {
                    if (handlePurchase(purchase)) {
                        verifiedPro = true
                    }
                }
                if (!verifiedPro) {
                    _isPro.value = false
                }
            }
        }
    }

    private fun handlePurchase(purchase: Purchase): Boolean {
        if (!purchase.products.contains(PRO_PRODUCT_ID)) return false
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return false

        val validSignature = BillingSecurity.verifyPurchase(
            base64PublicKey = PLAY_LICENSE_KEY_BASE64,
            signedData = purchase.originalJson,
            signature = purchase.signature
        )
        if (!validSignature) {
            _billingError.value = "Purchase signature verification failed"
            return false
        }

        if (!purchase.isAcknowledged) {
            val ackParams = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            billingClient.acknowledgePurchase(ackParams) { ackResult ->
                if (ackResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    _isPro.value = true
                } else {
                    _billingError.value = ackResult.debugMessage.ifBlank {
                        "Failed to acknowledge purchase"
                    }
                }
            }
        } else {
            _isPro.value = true
        }
        return true
    }
}
