package com.ilieinc.harborlauncher.donate

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.consumePurchase
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * [Harbor] Optional tips through Google Play Billing, used only by the Play build. Tips are consumable in-app
 * products that unlock nothing: Harbor has no paywalls. Each tip is consumed right after purchase so it can be given
 * again. No purchase data is stored or sent anywhere by Harbor; Google Play handles payment.
 */
class TipJar(context: Context, private val scope: CoroutineScope) : PurchasesUpdatedListener {

    data class Tip(val productId: String, val price: String, val details: ProductDetails)

    sealed interface State {
        data object Loading : State

        /** Play Billing or the tip products are not available (no Play Store, products not set up yet, offline). */
        data object Unavailable : State

        data class Ready(val tips: List<Tip>) : State
    }

    enum class Event { Thanks, Pending, Failed }

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _events = Channel<Event>(Channel.BUFFERED)
    val events: Flow<Event> = _events.receiveAsFlow()

    fun start() {
        scope.launch {
            if (!connect()) {
                _state.value = State.Unavailable
                return@launch
            }
            consumeOutstanding()
            loadTips()
        }
    }

    fun launchTip(activity: Activity, tip: Tip) {
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(tip.details).build()),
            )
            .build()
        val result = client.launchBillingFlow(activity, params)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            Log.w(TAG, "launchBillingFlow failed: ${result.responseCode}")
            _events.trySend(Event.Failed)
        }
    }

    fun release() {
        client.endConnection()
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> scope.launch {
                purchases.orEmpty().forEach { handle(it, fromUser = true) }
            }

            BillingClient.BillingResponseCode.USER_CANCELED -> Unit

            else -> {
                Log.w(TAG, "Purchase failed: ${result.responseCode}")
                _events.trySend(Event.Failed)
            }
        }
    }

    private suspend fun connect(): Boolean = suspendCancellableCoroutine { cont ->
        client.startConnection(
            object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    if (cont.isActive) cont.resume(result.responseCode == BillingClient.BillingResponseCode.OK)
                }

                override fun onBillingServiceDisconnected() {
                    // Auto service reconnection retries on the next call.
                }
            },
        )
    }

    private suspend fun loadTips() {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                TIP_PRODUCT_IDS.map {
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(it)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                },
            )
            .build()
        val result = client.queryProductDetails(params)
        val tips = result.productDetailsList.orEmpty()
            .mapNotNull { details ->
                val offer = details.oneTimePurchaseOfferDetails ?: return@mapNotNull null
                Tip(details.productId, offer.formattedPrice, details) to offer.priceAmountMicros
            }
            .sortedBy { it.second }
            .map { it.first }
        _state.value = if (tips.isEmpty()) State.Unavailable else State.Ready(tips)
    }

    /** Consumes tips bought earlier that were pending or not consumed (for example if the app was closed). */
    private suspend fun consumeOutstanding() {
        val result = client.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build(),
        )
        result.purchasesList.forEach { handle(it, fromUser = false) }
    }

    private suspend fun handle(purchase: Purchase, fromUser: Boolean) {
        if (purchase.products.none { it in TIP_PRODUCT_IDS }) return
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> {
                val consume = client.consumePurchase(
                    ConsumeParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build(),
                )
                if (consume.billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    _events.trySend(Event.Thanks)
                } else {
                    Log.w(TAG, "Consume failed: ${consume.billingResult.responseCode}")
                }
            }

            Purchase.PurchaseState.PENDING -> if (fromUser) _events.trySend(Event.Pending)

            else -> Unit
        }
    }

    companion object {
        private const val TAG = "TipJar"

        /** Consumable in-app products to create in the Play Console (Monetize > Products > In-app products). */
        val TIP_PRODUCT_IDS = listOf("harbor_tip_small", "harbor_tip_medium", "harbor_tip_large")
    }
}
