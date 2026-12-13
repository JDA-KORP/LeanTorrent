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
import com.iniquity.leantorrent.BuildConfig
import com.iniquity.leantorrent.engine.EnginePreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class ProTier(
    val productId: String,
    val title: String,
    val fallbackPrice: String,
    val isPatronTier: Boolean
) {
    SUPPORTER("leantorrent_pro_supporter", "Supporter", "$1.99", false),
    PRO("leantorrent_pro", "Standard Pro", "$3.99", false),
    BACKER("leantorrent_pro_backer", "Backer", "$7.99", true),
    PATRON("leantorrent_pro_patron", "Patron", "$14.99", true);

    companion object {
        val ALL_PRODUCT_IDS: Set<String> = entries.map { it.productId }.toSet()
        val PATRON_PRODUCT_IDS: Set<String> =
            entries.filter { it.isPatronTier }.map { it.productId }.toSet()
    }
}

enum class DebugTierOverride {
    REAL,
    FREE,
    PRO,
    PATRON
}

object BillingManager {

    const val PRO_PRODUCT_ID = "leantorrent_pro"

    // Set your Google Play Console Base64-encoded RSA public key here for production builds.
    private const val PLAY_LICENSE_KEY_BASE64 = ""
    private const val MAX_RECONNECT_ATTEMPTS = 3
    internal const val REVIEWER_PATRON_CODE = "PLAY_REVIEW_PATRON"

    @Volatile
    private var initialized = false

    private lateinit var appContext: Context
    private lateinit var billingClient: BillingClient
    private val billingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _billingHasResolvedRealPurchasesFlow = MutableStateFlow(false)

    private val _reviewerPatronUnlockedFlow = MutableStateFlow(false)
    val reviewerPatronUnlockedFlow: StateFlow<Boolean> = _reviewerPatronUnlockedFlow.asStateFlow()

    private val _hasResolvedRealPurchasesFlow = MutableStateFlow(false)
    val hasResolvedRealPurchasesFlow: StateFlow<Boolean> = _hasResolvedRealPurchasesFlow.asStateFlow()

    private val entitlementLock = Any()
    private var reconnectAttempts = 0
    private var reconnectJob: Job? = null

    private val productDetailsMap = mutableMapOf<String, ProductDetails>()
    private val ownedProductIds = mutableSetOf<String>()

    private val _billingIsPro = MutableStateFlow(false)
    private val _billingIsPatron = MutableStateFlow(false)

    private val _isPro = MutableStateFlow(false)
    val isPro: StateFlow<Boolean> = _isPro.asStateFlow()

    private val _isPatron = MutableStateFlow(false)
    val isPatron: StateFlow<Boolean> = _isPatron.asStateFlow()

    private val _tierPrices = MutableStateFlow<Map<String, String>>(emptyMap())
    val tierPrices: StateFlow<Map<String, String>> = _tierPrices.asStateFlow()

    private val _debugOverride = MutableStateFlow(DebugTierOverride.REAL)
    val debugOverride: StateFlow<DebugTierOverride> = _debugOverride.asStateFlow()

    private val _billingError = MutableStateFlow<String?>(null)
    val billingError: StateFlow<String?> = _billingError.asStateFlow()

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                _billingHasResolvedRealPurchasesFlow.value = true
                purchases?.forEach { handlePurchase(it) }
                recomputeEntitlements()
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
        appContext = context.applicationContext
        billingClient = BillingClient.newBuilder(appContext)
            .setListener(purchasesUpdatedListener)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .build()
            )
            .build()
        initialized = true
        billingScope.launch {
            val unlocked = EnginePreferences.load(appContext).reviewerPatronUnlocked
            synchronized(entitlementLock) {
                _reviewerPatronUnlockedFlow.value = unlocked
                syncEffectiveEntitlementsLocked()
            }
            connectAndQuery()
        }
    }

    fun launchPurchaseFlow(activity: Activity, productId: String = PRO_PRODUCT_ID) {
        if (!initialized) {
            initialize(activity.applicationContext)
        }
        if (!billingClient.isReady) {
            connectAndQuery()
            _billingError.value = "Connecting to Google Play Billing, please try again"
            return
        }
        val details = productDetailsMap[productId]
        if (details == null) {
            connectAndQuery()
            _billingError.value = "Play Store product details unavailable for $productId"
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

    fun setDebugOverride(override: DebugTierOverride) {
        if (!BuildConfig.DEBUG) return
        _debugOverride.value = override
        recomputeEntitlements()
    }

    fun seedCachedEntitlements(cachedPro: Boolean, cachedPatron: Boolean) {
        synchronized(entitlementLock) {
            if (_billingHasResolvedRealPurchasesFlow.value) return
            if (BuildConfig.DEBUG && _debugOverride.value != DebugTierOverride.REAL) return
            _billingIsPro.value = cachedPro
            _billingIsPatron.value = cachedPatron
            syncEffectiveEntitlementsLocked()
        }
    }

    fun unlockReviewerPatron(code: String): Boolean {
        if (!code.trim().equals(REVIEWER_PATRON_CODE, ignoreCase = true)) {
            return false
        }
        synchronized(entitlementLock) {
            _reviewerPatronUnlockedFlow.value = true
            syncEffectiveEntitlementsLocked()
        }
        if (initialized) {
            billingScope.launch {
                EnginePreferences.set(appContext, EnginePreferences.KEY_REVIEWER_PATRON_UNLOCKED, true)
            }
        }
        return true
    }

    fun clearReviewerPatronUnlock() {
        synchronized(entitlementLock) {
            _reviewerPatronUnlockedFlow.value = false
            syncEffectiveEntitlementsLocked()
        }
        if (initialized) {
            billingScope.launch {
                EnginePreferences.set(appContext, EnginePreferences.KEY_REVIEWER_PATRON_UNLOCKED, false)
            }
        }
        recomputeEntitlements()
    }

    internal fun resetForTest() {
        synchronized(entitlementLock) {
            ownedProductIds.clear()
            _billingHasResolvedRealPurchasesFlow.value = false
            _billingIsPro.value = false
            _billingIsPatron.value = false
            _reviewerPatronUnlockedFlow.value = false
            syncEffectiveEntitlementsLocked()
        }
    }

    internal fun applyQueriedOwnedProducts(productIds: Set<String>) {
        synchronized(entitlementLock) {
            ownedProductIds.clear()
            ownedProductIds.addAll(productIds)
            _billingHasResolvedRealPurchasesFlow.value = true
        }
        recomputeEntitlements()
    }

    fun refreshPurchases() {
        if (!initialized) return
        connectAndQuery()
    }

    fun clearError() {
        _billingError.value = null
    }

    private fun connectAndQuery() {
        if (!initialized) return
        if (billingClient.isReady) {
            reconnectAttempts = 0
            queryProductDetails()
            queryExistingPurchases()
            return
        }
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    reconnectAttempts = 0
                    reconnectJob?.cancel()
                    queryProductDetails()
                    queryExistingPurchases()
                } else if (
                    billingResult.responseCode == BillingClient.BillingResponseCode.SERVICE_DISCONNECTED ||
                    billingResult.responseCode == BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE ||
                    billingResult.responseCode == BillingClient.BillingResponseCode.ERROR ||
                    billingResult.responseCode == BillingClient.BillingResponseCode.NETWORK_ERROR
                ) {
                    scheduleReconnect()
                }
            }

            override fun onBillingServiceDisconnected() {
                scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        if (!initialized || reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) return
        if (reconnectJob?.isActive == true) return
        val attempt = reconnectAttempts++
        val delayMs = 1000L shl attempt
        reconnectJob = billingScope.launch {
            delay(delayMs)
            if (initialized && !billingClient.isReady) {
                connectAndQuery()
            }
        }
    }

    private fun queryProductDetails() {
        val productList = ProTier.entries.map { tier ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(tier.productId)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()

        billingClient.queryProductDetailsAsync(params) { billingResult, queryProductDetailsResult ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                val updatedPrices = mutableMapOf<String, String>()
                for (details in queryProductDetailsResult.productDetailsList) {
                    productDetailsMap[details.productId] = details
                    details.oneTimePurchaseOfferDetails?.formattedPrice?.let { price ->
                        updatedPrices[details.productId] = price
                    }
                }
                _tierPrices.value = updatedPrices
            }
        }
    }

    private fun queryExistingPurchases() {
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()

        billingClient.queryPurchasesAsync(params) { billingResult, purchases ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                synchronized(entitlementLock) {
                    ownedProductIds.clear()
                }
                for (purchase in purchases) {
                    handlePurchase(purchase)
                }
                _billingHasResolvedRealPurchasesFlow.value = true
                recomputeEntitlements()
            }
        }
    }

    private fun handlePurchase(purchase: Purchase) {
        val matchingProducts = purchase.products.filter { it in ProTier.ALL_PRODUCT_IDS }
        if (matchingProducts.isEmpty()) return
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return

        val validSignature = BillingSecurity.verifyPurchase(
            base64PublicKey = PLAY_LICENSE_KEY_BASE64,
            signedData = purchase.originalJson,
            signature = purchase.signature
        )
        if (!validSignature) {
            _billingError.value = "Purchase signature verification failed"
            return
        }

        if (!purchase.isAcknowledged) {
            val ackParams = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            billingClient.acknowledgePurchase(ackParams) { ackResult ->
                if (ackResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    synchronized(entitlementLock) {
                        ownedProductIds.addAll(matchingProducts)
                    }
                    recomputeEntitlements()
                } else {
                    _billingError.value = ackResult.debugMessage.ifBlank {
                        "Failed to acknowledge purchase"
                    }
                }
            }
        } else {
            synchronized(entitlementLock) {
                ownedProductIds.addAll(matchingProducts)
            }
        }
    }

    private fun syncEffectiveEntitlementsLocked() {
        val reviewerUnlocked = _reviewerPatronUnlockedFlow.value
        _hasResolvedRealPurchasesFlow.value = _billingHasResolvedRealPurchasesFlow.value || reviewerUnlocked
        _isPro.value = _billingIsPro.value || reviewerUnlocked
        _isPatron.value = _billingIsPatron.value || reviewerUnlocked
    }

    private fun recomputeEntitlements() {
        synchronized(entitlementLock) {
            if (BuildConfig.DEBUG) {
                when (_debugOverride.value) {
                    DebugTierOverride.FREE -> {
                        _billingIsPro.value = false
                        _billingIsPatron.value = false
                        syncEffectiveEntitlementsLocked()
                        return
                    }
                    DebugTierOverride.PRO -> {
                        _billingIsPro.value = true
                        _billingIsPatron.value = false
                        syncEffectiveEntitlementsLocked()
                        return
                    }
                    DebugTierOverride.PATRON -> {
                        _billingIsPro.value = true
                        _billingIsPatron.value = true
                        syncEffectiveEntitlementsLocked()
                        return
                    }
                    DebugTierOverride.REAL -> Unit
                }
            }

            val snapshot = ownedProductIds.toSet()
            val realPro = snapshot.any { it in ProTier.ALL_PRODUCT_IDS }
            val realPatron = snapshot.any { it in ProTier.PATRON_PRODUCT_IDS }

            val resolvedReal = _billingHasResolvedRealPurchasesFlow.value
            if (resolvedReal || realPro || realPatron) {
                _billingIsPro.value = realPro
                _billingIsPatron.value = realPatron
                if (initialized && resolvedReal) {
                    billingScope.launch {
                        EnginePreferences.setCachedEntitlements(appContext, realPro, realPatron)
                    }
                }
            }
            syncEffectiveEntitlementsLocked()
        }
    }
}
