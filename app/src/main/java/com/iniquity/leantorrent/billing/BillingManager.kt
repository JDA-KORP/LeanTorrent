package com.iniquity.leantorrent.billing

import android.app.Activity
import android.content.Context
import androidx.annotation.StringRes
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
import com.iniquity.leantorrent.R
import com.iniquity.leantorrent.engine.EnginePreferences
import com.iniquity.core.i18n.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class ProTier(
    val productId: String,
    val title: String,
    val isPatronTier: Boolean
) {
    PRO("leantorrent_pro", "Standard Pro", false),
    PATRON("leantorrent_pro_patron", "Patron", true);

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

    private val playLicenseKeyBase64: String
        get() = BuildConfig.PLAY_LICENSE_KEY_BASE64

    @Volatile
    private var initialized = false

    private lateinit var appContext: Context
    private lateinit var billingClient: BillingClient
    private val billingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _billingHasResolvedRealPurchasesFlow = MutableStateFlow(false)

    private val _hasResolvedRealPurchasesFlow = MutableStateFlow(false)
    val hasResolvedRealPurchasesFlow: StateFlow<Boolean> = _hasResolvedRealPurchasesFlow.asStateFlow()

    private val entitlementLock = Any()
    private val isConnecting = AtomicBoolean(false)

    private val productDetailsMap = ConcurrentHashMap<String, ProductDetails>()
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

    private val _billingError = MutableStateFlow<UiText?>(null)
    val billingError: StateFlow<UiText?> = _billingError.asStateFlow()

    private fun billingErrorText(result: BillingResult, @StringRes fallbackRes: Int): UiText {
        val msg = result.debugMessage
        return if (msg.isNotBlank()) UiText.DynamicString(msg) else UiText.StringResource(fallbackRes)
    }

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                _billingHasResolvedRealPurchasesFlow.value = true
                purchases?.forEach { handlePurchase(it) }
                recomputeEntitlements()
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> Unit
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                queryExistingPurchases()
            }
            else -> {
                _billingError.value = billingErrorText(billingResult, R.string.billing_error_purchase_failed)
            }
        }
    }

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        billingClient = BillingClient.newBuilder(appContext)
            .setListener(purchasesUpdatedListener)
            .enableAutoServiceReconnection()
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .build()
            )
            .build()
        initialized = true
        billingScope.launch {
            connectAndQuery()
        }
    }

    fun launchPurchaseFlow(activity: Activity, productId: String = PRO_PRODUCT_ID) {
        if (!initialized) {
            initialize(activity.applicationContext)
        }
        if (!billingClient.isReady) {
            connectAndQuery()
            _billingError.value = UiText.StringResource(R.string.billing_error_connecting)
            return
        }
        val details = productDetailsMap[productId]
        if (details == null) {
            connectAndQuery()
            _billingError.value = UiText.StringResource(R.string.billing_error_product_unavailable, productId)
            return
        }
        val productDetailsParamsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
        val offerToken = details.oneTimePurchaseOfferDetails?.offerToken
            ?: details.oneTimePurchaseOfferDetailsList?.firstOrNull()?.offerToken
        if (!offerToken.isNullOrBlank()) {
            productDetailsParamsBuilder.setOfferToken(offerToken)
        }
        val productDetailsParams = productDetailsParamsBuilder.build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productDetailsParams))
            .build()
        val result = billingClient.launchBillingFlow(activity, flowParams)
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK,
            BillingClient.BillingResponseCode.USER_CANCELED -> Unit
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                queryExistingPurchases()
            }
            else -> {
                _billingError.value = billingErrorText(result, R.string.billing_error_purchase_failed)
            }
        }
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

    internal fun resetForTest() {
        synchronized(entitlementLock) {
            ownedProductIds.clear()
            _billingHasResolvedRealPurchasesFlow.value = false
            _billingIsPro.value = false
            _billingIsPatron.value = false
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

    fun restorePurchases() {
        if (!initialized) return
        if (!billingClient.isReady) {
            _billingError.value = UiText.StringResource(R.string.billing_error_connecting)
            connectAndQuery()
            return
        }
        _billingError.value = UiText.StringResource(R.string.billing_restore_restoring)
        queryExistingPurchases(userInitiated = true)
    }

    fun clearError() {
        _billingError.value = null
    }

    private fun connectAndQuery() {
        if (!initialized) return
        if (billingClient.isReady) {
            if (productDetailsMap.size < ProTier.entries.size) {
                queryProductDetails()
            }
            queryExistingPurchases()
            return
        }
        if (!isConnecting.compareAndSet(false, true)) return
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                isConnecting.set(false)
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    if (productDetailsMap.size < ProTier.entries.size) {
                        queryProductDetails()
                    }
                    queryExistingPurchases()
                }
            }

            override fun onBillingServiceDisconnected() {
                isConnecting.set(false)
            }
        })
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
                    val formattedPrice = details.oneTimePurchaseOfferDetails?.formattedPrice
                        ?: details.oneTimePurchaseOfferDetailsList?.firstOrNull()?.formattedPrice
                    if (!formattedPrice.isNullOrBlank()) {
                        updatedPrices[details.productId] = formattedPrice
                    }
                }
                _tierPrices.value = updatedPrices
            }
        }
    }

    private fun queryExistingPurchases(userInitiated: Boolean = false) {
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
                if (userInitiated) {
                    _billingError.value = if (_isPro.value || _isPatron.value) {
                        UiText.StringResource(R.string.billing_restore_complete)
                    } else {
                        UiText.StringResource(R.string.billing_restore_none)
                    }
                }
            } else if (userInitiated) {
                _billingError.value = billingErrorText(billingResult, R.string.billing_error_connecting)
            }
        }
    }

    private fun handlePurchase(purchase: Purchase) {
        val matchingProducts = purchase.products.filter { it in ProTier.ALL_PRODUCT_IDS }
        if (matchingProducts.isEmpty()) return
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return

        val validSignature = BillingSecurity.verifyPurchase(
            base64PublicKey = playLicenseKeyBase64,
            signedData = purchase.originalJson,
            signature = purchase.signature
        )
        if (!validSignature) {
            _billingError.value = UiText.StringResource(R.string.billing_error_signature_failed)
            return
        }

        synchronized(entitlementLock) {
            ownedProductIds.addAll(matchingProducts)
        }

        if (!purchase.isAcknowledged) {
            val ackParams = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            billingClient.acknowledgePurchase(ackParams) { ackResult ->
                if (ackResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    _billingError.value = billingErrorText(
                        ackResult,
                        R.string.billing_error_acknowledge_failed
                    )
                }
            }
        }
    }

    private fun syncEffectiveEntitlementsLocked() {
        _hasResolvedRealPurchasesFlow.value = _billingHasResolvedRealPurchasesFlow.value
        _isPro.value = _billingIsPro.value
        _isPatron.value = _billingIsPatron.value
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
