package com.javimetallab.shop

import android.app.Application
import androidx.activity.ComponentActivity
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The purchase through Google Play. */
class PlayBilling(app: Application) : Billing {

    override val state = MutableStateFlow(BillingState())
    private var product: ProductDetails? = null
    private var connecting = false

    private val client = BillingClient.newBuilder(app)
        .setListener { result, purchases ->
            when (result.responseCode) {
                BillingResponseCode.OK -> purchases?.let(::read)
                // Bought before, on another phone for instance: read it from the store.
                BillingResponseCode.ITEM_ALREADY_OWNED -> queryPurchases()
                else -> Unit
            }
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    override fun refresh() {
        if (client.isReady) return query()
        if (connecting) return
        connecting = true
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                connecting = false
                if (result.responseCode == BillingResponseCode.OK) query()
            }

            override fun onBillingServiceDisconnected() {
                connecting = false
            }
        })
    }

    private fun query() {
        queryPurchases()
        val wanted = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(REMOVE_ADS)
            .setProductType(ProductType.INAPP)
            .build()
        client.queryProductDetailsAsync(
            QueryProductDetailsParams.newBuilder().setProductList(listOf(wanted)).build()
        ) { result, found ->
            if (result.responseCode != BillingResponseCode.OK) return@queryProductDetailsAsync
            product = found.productDetailsList.firstOrNull()
            state.update { it.copy(price = product?.oneTimePurchaseOfferDetails?.formattedPrice) }
        }
    }

    private fun queryPurchases() {
        client.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build()
        ) { result, purchases ->
            if (result.responseCode == BillingResponseCode.OK) read(purchases)
        }
    }

    private fun read(purchases: List<Purchase>) {
        val mine = purchases.filter { REMOVE_ADS in it.products }
        val paid = mine.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        state.update {
            it.copy(
                owned = paid.isNotEmpty(),
                pending = paid.isEmpty() &&
                    mine.any { p -> p.purchaseState == Purchase.PurchaseState.PENDING }
            )
        }
        // Google gives the money back after three days if the app does not confirm it.
        paid.filterNot { it.isAcknowledged }.forEach {
            client.acknowledgePurchase(
                AcknowledgePurchaseParams.newBuilder().setPurchaseToken(it.purchaseToken).build()
            ) { /* If it fails, the next opening tries again. */ }
        }
    }

    override fun buy(activity: ComponentActivity) {
        val details = product ?: return refresh()
        val item = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .apply { details.oneTimePurchaseOfferDetails?.offerToken?.let(::setOfferToken) }
            .build()
        client.launchBillingFlow(
            activity,
            BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(item)).build()
        )
    }
}
