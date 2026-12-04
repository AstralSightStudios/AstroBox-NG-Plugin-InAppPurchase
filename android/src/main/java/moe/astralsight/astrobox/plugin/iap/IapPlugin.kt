package moe.astralsight.astrobox.plugin.iap

import android.app.Activity
import android.os.Build
import android.util.Log
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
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
import com.android.billingclient.api.QueryProductDetailsResult
import com.android.billingclient.api.QueryPurchasesParams
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

@InvokeArg
class GetProductsArgs {
    var productIds: List<String> = emptyList()
}

@InvokeArg
class PurchaseArgs {
    lateinit var productId: String
    var offerToken: String? = null
    var obfuscatedAccountId: String? = null
}

@InvokeArg
class FinishTransactionArgs {
    lateinit var transactionId: String
    var purchaseToken: String? = null
}

private data class PurchaseUpdateEvent(
    val billingResult: BillingResult,
    val purchases: List<Purchase>?,
)

@TauriPlugin
class IapPlugin(private val activity: Activity) : Plugin(activity) {
    companion object {
        private const val TAG = "AstroBoxIap"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectMutex = Mutex()
    private val productDetailsCache = ConcurrentHashMap<String, ProductDetails>()
    private val pendingPurchase = AtomicReference<CompletableDeferred<PurchaseUpdateEvent>?>(null)

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        val deferred = pendingPurchase.getAndSet(null)
        if (deferred != null) {
            deferred.complete(PurchaseUpdateEvent(billingResult, purchases))
        } else {
            Log.d(
                TAG,
                "Received unsolicited purchase update: code=${billingResult.responseCode} count=${purchases?.size ?: 0}",
            )
        }
    }

    private val billingClient: BillingClient by lazy {
        BillingClient.newBuilder(activity.applicationContext)
            .setListener(purchasesUpdatedListener)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .enablePrepaidPlans()
                    .build()
            )
            .enableAutoServiceReconnection()
            .build()
    }

    private fun resolveInstallerPackage(): String? {
        return runCatching {
            val pm = activity.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val info = pm.getInstallSourceInfo(activity.packageName)
                info.installingPackageName ?: info.initiatingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(activity.packageName)
            }
        }.getOrNull()
    }

    private suspend fun ensureConnected(): BillingResult = connectMutex.withLock {
        if (billingClient.isReady) {
            return BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.OK)
                .build()
        }

        suspendCancellableCoroutine { continuation ->
            val settled = AtomicBoolean(false)
            billingClient.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(billingResult: BillingResult) {
                    if (settled.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resume(billingResult)
                    }
                }

                override fun onBillingServiceDisconnected() {
                    Log.w(TAG, "Google Play Billing service disconnected")
                    if (settled.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resume(
                            BillingResult.newBuilder()
                                .setResponseCode(BillingClient.BillingResponseCode.SERVICE_DISCONNECTED)
                                .setDebugMessage("Billing service disconnected")
                                .build()
                        )
                    }
                }
            })
        }
    }

    private fun formatBillingError(prefix: String, result: BillingResult): String {
        val detail = result.debugMessage.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        return "$prefix: code=${result.responseCode}$detail"
    }

    private suspend fun queryProductDetailsCompat(
        params: QueryProductDetailsParams,
    ): Pair<BillingResult, List<ProductDetails>> = suspendCancellableCoroutine { continuation ->
        val settled = AtomicBoolean(false)
        billingClient.queryProductDetailsAsync(params) { billingResult: BillingResult, result: QueryProductDetailsResult ->
            if (settled.compareAndSet(false, true) && continuation.isActive) {
                continuation.resume(billingResult to result.productDetailsList)
            }
        }
    }

    private suspend fun queryPurchasesCompat(
        productType: String,
    ): Pair<BillingResult, List<Purchase>> = suspendCancellableCoroutine { continuation ->
        val settled = AtomicBoolean(false)
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(productType)
            .build()
        billingClient.queryPurchasesAsync(params) { billingResult, purchases ->
            if (settled.compareAndSet(false, true) && continuation.isActive) {
                continuation.resume(billingResult to purchases)
            }
        }
    }

    private suspend fun acknowledgePurchaseCompat(
        purchaseToken: String,
    ): BillingResult = suspendCancellableCoroutine { continuation ->
        val settled = AtomicBoolean(false)
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchaseToken)
            .build()
        billingClient.acknowledgePurchase(params) { billingResult ->
            if (settled.compareAndSet(false, true) && continuation.isActive) {
                continuation.resume(billingResult)
            }
        }
    }

    private suspend fun queryProductsByType(
        productIds: List<String>,
        productType: String,
    ): Pair<BillingResult, List<ProductDetails>> {
        if (productIds.isEmpty()) {
            return BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.OK)
                .build() to emptyList()
        }

        val queryProducts = productIds.distinct().map { id ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(id)
                .setProductType(productType)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(queryProducts)
            .build()

        val (billingResult, details) = queryProductDetailsCompat(params)
        details.forEach { productDetailsCache[it.productId] = it }
        return billingResult to details
    }

    private fun selectSubscriptionOffer(
        details: ProductDetails,
        basePlanId: String?,
    ): ProductDetails.SubscriptionOfferDetails? {
        val offers = details.subscriptionOfferDetails.orEmpty()
        if (offers.isEmpty()) return null

        val matchingBase = if (basePlanId != null) {
            offers.filter { it.basePlanId == basePlanId }
        } else {
            offers
        }
        if (matchingBase.isEmpty()) return null

        // 优先选用基础方案本身(offerId == null)，保证展示的是稳定续费价；若仅存在优惠方案则回退第一项
        return matchingBase.firstOrNull { it.offerId == null } ?: matchingBase.first()
    }

    private fun toProductJsObject(
        parsed: ParsedProductId,
        details: ProductDetails,
    ): JSObject? {
        return when (details.productType) {
            BillingClient.ProductType.SUBS -> {
                val offer = selectSubscriptionOffer(details, parsed.basePlanId) ?: return null
                val phases = offer.pricingPhases.pricingPhaseList
                val pricingPhase = phases.lastOrNull() ?: return null
                JSObject().apply {
                    put("id", parsed.rawId)
                    put("displayName", details.name)
                    put("description", details.description)
                    put("displayPrice", pricingPhase.formattedPrice)
                    put("price", pricingPhase.priceAmountMicros / 1_000_000.0)
                    put("currencyCode", pricingPhase.priceCurrencyCode)
                    put("subscriptionPeriod", pricingPhase.billingPeriod)
                    put("offerToken", offer.offerToken)
                }
            }
            BillingClient.ProductType.INAPP -> {
                val offer = details.oneTimePurchaseOfferDetails ?: return null
                JSObject().apply {
                    put("id", parsed.rawId)
                    put("displayName", details.name)
                    put("description", details.description)
                    put("displayPrice", offer.formattedPrice)
                    put("price", offer.priceAmountMicros / 1_000_000.0)
                    put("currencyCode", offer.priceCurrencyCode)
                    put("subscriptionPeriod", null)
                }
            }
            else -> null
        }
    }

    private fun purchaseToJsObject(purchase: Purchase): JSObject {
        val token = purchase.purchaseToken
        val orderId = purchase.orderId?.takeIf { it.isNotBlank() }
        val productId = purchase.products.firstOrNull().orEmpty()
        return JSObject().apply {
            put("transactionId", orderId ?: token)
            put("originalTransactionId", normalizeOriginalOrderId(orderId, token))
            put("productId", productId)
            put("expiresDateMs", null)
            put("purchaseToken", token)
        }
    }

    private suspend fun queryAllActivePurchases(): List<Purchase> {
        val (subsBillingResult, subsPurchases) = queryPurchasesCompat(BillingClient.ProductType.SUBS)
        if (subsBillingResult.responseCode != BillingClient.BillingResponseCode.OK) {
            throw IllegalStateException(
                formatBillingError("query_purchases_failed", subsBillingResult)
            )
        }

        val (inAppBillingResult, inAppPurchases) = queryPurchasesCompat(BillingClient.ProductType.INAPP)

        val combined = LinkedHashMap<String, Purchase>()
        subsPurchases.forEach { combined[it.purchaseToken] = it }
        if (inAppBillingResult.responseCode == BillingClient.BillingResponseCode.OK) {
            inAppPurchases.forEach { combined.putIfAbsent(it.purchaseToken, it) }
        }
        return combined.values.toList()
    }

    @Command
    fun getRuntimeInfo(invoke: Invoke) {
        val installer = resolveInstallerPackage()
        val isPlayStore = isPlayStoreInstaller(installer)
        val result = JSObject().apply {
            put("provider", if (isPlayStore) "playstore" else "none")
            put("available", isPlayStore)
            if (installer != null) {
                put("installerPackage", installer)
            }
        }
        invoke.resolve(result)
    }

    @Command
    fun getProducts(invoke: Invoke) {
        val args = invoke.parseArgs(GetProductsArgs::class.java)
        val parsedIds = args.productIds.map(::parseProductId).filter { it.productId.isNotEmpty() }
        if (parsedIds.isEmpty()) {
            val response = JSObject().apply { put("products", JSArray()) }
            invoke.resolve(response)
            return
        }

        scope.launch {
            try {
                val connectResult = ensureConnected()
                if (connectResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    invoke.reject(formatBillingError("billing_connect_failed", connectResult))
                    return@launch
                }

                val uniqueProductIds = parsedIds.map { it.productId }.distinct()
                val (subsResult, subsDetails) = queryProductsByType(
                    uniqueProductIds,
                    BillingClient.ProductType.SUBS,
                )
                if (subsResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    invoke.reject(formatBillingError("get_products_failed", subsResult))
                    return@launch
                }

                val detailsById = HashMap<String, ProductDetails>()
                subsDetails.forEach { detailsById[it.productId] = it }

                val missingIds = uniqueProductIds.filterNot { detailsById.containsKey(it) }
                if (missingIds.isNotEmpty()) {
                    val (inAppResult, inAppDetails) = queryProductsByType(
                        missingIds,
                        BillingClient.ProductType.INAPP,
                    )
                    if (inAppResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        inAppDetails.forEach { detailsById[it.productId] = it }
                    }
                }

                val productsJson = JSArray()
                parsedIds.forEach { parsed ->
                    val details = detailsById[parsed.productId] ?: return@forEach
                    val productObj = toProductJsObject(parsed, details) ?: return@forEach
                    productsJson.put(productObj)
                }

                val response = JSObject().apply { put("products", productsJson) }
                invoke.resolve(response)
            } catch (error: Exception) {
                invoke.reject("get_products_failed: ${error.localizedMessage ?: error.javaClass.simpleName}")
            }
        }
    }

    @Command
    fun purchase(invoke: Invoke) {
        val args = invoke.parseArgs(PurchaseArgs::class.java)
        val parsed = parseProductId(args.productId)
        if (parsed.productId.isEmpty()) {
            invoke.reject("invalid_product_id")
            return
        }

        val deferred = CompletableDeferred<PurchaseUpdateEvent>()
        if (!pendingPurchase.compareAndSet(null, deferred)) {
            invoke.reject("purchase_in_progress")
            return
        }

        scope.launch {
            try {
                val connectResult = ensureConnected()
                if (connectResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    pendingPurchase.compareAndSet(deferred, null)
                    invoke.reject(formatBillingError("billing_connect_failed", connectResult))
                    return@launch
                }

                var details = productDetailsCache[parsed.productId]
                if (details == null) {
                    val (subsResult, subsList) = queryProductsByType(
                        listOf(parsed.productId),
                        BillingClient.ProductType.SUBS,
                    )
                    if (subsResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        details = subsList.firstOrNull()
                    }
                }
                if (details == null) {
                    val (inAppResult, inAppList) = queryProductsByType(
                        listOf(parsed.productId),
                        BillingClient.ProductType.INAPP,
                    )
                    if (inAppResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        details = inAppList.firstOrNull()
                    }
                }
                if (details == null) {
                    pendingPurchase.compareAndSet(deferred, null)
                    invoke.reject("product_not_found")
                    return@launch
                }

                val productParamsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder()
                    .setProductDetails(details)
                if (details.productType == BillingClient.ProductType.SUBS) {
                    val offerToken = args.offerToken?.takeIf { it.isNotBlank() }
                        ?: selectSubscriptionOffer(details, parsed.basePlanId)?.offerToken
                    if (offerToken.isNullOrBlank()) {
                        pendingPurchase.compareAndSet(deferred, null)
                        invoke.reject("offer_not_found")
                        return@launch
                    }
                    productParamsBuilder.setOfferToken(offerToken)
                }

                val flowBuilder = BillingFlowParams.newBuilder()
                    .setProductDetailsParamsList(listOf(productParamsBuilder.build()))
                args.obfuscatedAccountId?.takeIf { it.isNotBlank() }?.let {
                    flowBuilder.setObfuscatedAccountId(it)
                }

                val launchResult = CompletableDeferred<BillingResult>()
                activity.runOnUiThread {
                    try {
                        launchResult.complete(
                            billingClient.launchBillingFlow(activity, flowBuilder.build())
                        )
                    } catch (error: Throwable) {
                        launchResult.completeExceptionally(error)
                    }
                }

                val billingLaunchResult = launchResult.await()
                if (billingLaunchResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    pendingPurchase.compareAndSet(deferred, null)
                    handleNonOkPurchaseResult(invoke, billingLaunchResult, parsed.productId)
                    return@launch
                }

                val update = deferred.await()
                when (update.billingResult.responseCode) {
                    BillingClient.BillingResponseCode.OK -> {
                        val purchase = update.purchases
                            ?.firstOrNull { parsed.productId in it.products }
                            ?: update.purchases?.firstOrNull()
                        if (purchase == null) {
                            invoke.reject("purchase_missing_transaction")
                            return@launch
                        }
                        when (purchase.purchaseState) {
                            Purchase.PurchaseState.PURCHASED -> {
                                // 不在这里 acknowledge：等服务端验单发放后再由前端调 finishTransaction，
                                // 中途失败的购买会留在 getUnfinishedTransactions 里等待补验。
                                invoke.resolve(
                                    JSObject().apply {
                                        put("status", "success")
                                        put("transaction", purchaseToJsObject(purchase))
                                    }
                                )
                            }
                            Purchase.PurchaseState.PENDING -> {
                                invoke.resolve(
                                    JSObject().apply {
                                        put("status", "pending")
                                        put("transaction", null)
                                    }
                                )
                            }
                            else -> invoke.reject("purchase_unknown_state")
                        }
                    }
                    else -> handleNonOkPurchaseResult(invoke, update.billingResult, parsed.productId)
                }
            } catch (error: Exception) {
                pendingPurchase.compareAndSet(deferred, null)
                invoke.reject("purchase_failed: ${error.localizedMessage ?: error.javaClass.simpleName}")
            }
        }
    }

    private suspend fun handleNonOkPurchaseResult(
        invoke: Invoke,
        result: BillingResult,
        productId: String,
    ) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                invoke.resolve(
                    JSObject().apply {
                        put("status", "cancelled")
                        put("transaction", null)
                    }
                )
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                // 若存在未确认的同商品购买，直接返回以便前端继续完成服务端验单与确认
                val existing = runCatching { queryAllActivePurchases() }
                    .getOrNull()
                    ?.firstOrNull {
                        productId in it.products &&
                            it.purchaseState == Purchase.PurchaseState.PURCHASED &&
                            !it.isAcknowledged
                    }
                if (existing != null) {
                    invoke.resolve(
                        JSObject().apply {
                            put("status", "success")
                            put("transaction", purchaseToJsObject(existing))
                        }
                    )
                } else {
                    invoke.reject("item_already_owned")
                }
            }
            else -> invoke.reject(formatBillingError("purchase_failed", result))
        }
    }

    @Command
    fun restorePurchases(invoke: Invoke) {
        scope.launch {
            try {
                val connectResult = ensureConnected()
                if (connectResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    invoke.reject(formatBillingError("billing_connect_failed", connectResult))
                    return@launch
                }

                val transactions = JSArray()
                queryAllActivePurchases()
                    .filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                    .forEach { transactions.put(purchaseToJsObject(it)) }

                invoke.resolve(JSObject().apply { put("transactions", transactions) })
            } catch (error: Exception) {
                invoke.reject("restore_purchases_failed: ${error.localizedMessage ?: error.javaClass.simpleName}")
            }
        }
    }

    @Command
    fun getUnfinishedTransactions(invoke: Invoke) {
        scope.launch {
            try {
                val connectResult = ensureConnected()
                if (connectResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    invoke.reject(formatBillingError("billing_connect_failed", connectResult))
                    return@launch
                }

                val transactions = JSArray()
                queryAllActivePurchases()
                    .filter {
                        it.purchaseState == Purchase.PurchaseState.PURCHASED &&
                            !it.isAcknowledged
                    }
                    .forEach { transactions.put(purchaseToJsObject(it)) }

                invoke.resolve(JSObject().apply { put("transactions", transactions) })
            } catch (error: Exception) {
                invoke.reject("get_unfinished_failed: ${error.localizedMessage ?: error.javaClass.simpleName}")
            }
        }
    }

    @Command
    fun finishTransaction(invoke: Invoke) {
        val args = invoke.parseArgs(FinishTransactionArgs::class.java)
        val targetToken = args.purchaseToken?.takeIf { it.isNotBlank() }
        val targetId = args.transactionId.trim()

        scope.launch {
            try {
                val connectResult = ensureConnected()
                if (connectResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    invoke.reject(formatBillingError("billing_connect_failed", connectResult))
                    return@launch
                }

                val matched = queryAllActivePurchases().firstOrNull { purchase ->
                    (targetToken != null && purchase.purchaseToken == targetToken) ||
                        purchase.purchaseToken == targetId ||
                        purchase.orderId == targetId
                }

                val tokenToAck = when {
                    matched != null && matched.isAcknowledged -> {
                        invoke.resolve()
                        return@launch
                    }
                    matched != null -> matched.purchaseToken
                    targetToken != null -> targetToken
                    else -> {
                        // 找不到视为已确认，幂等处理
                        invoke.resolve()
                        return@launch
                    }
                }

                val ackResult = acknowledgePurchaseCompat(tokenToAck)
                if (
                    ackResult.responseCode == BillingClient.BillingResponseCode.OK ||
                    ackResult.responseCode == BillingClient.BillingResponseCode.ITEM_NOT_OWNED
                ) {
                    invoke.resolve()
                } else {
                    invoke.reject(formatBillingError("finish_transaction_failed", ackResult))
                }
            } catch (error: Exception) {
                invoke.reject("finish_transaction_failed: ${error.localizedMessage ?: error.javaClass.simpleName}")
            }
        }
    }
}
