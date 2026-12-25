package com.javimetallab.shop

import android.app.Application
import androidx.activity.ComponentActivity
import com.gaa.sdk.iap.AcknowledgeParams
import com.gaa.sdk.iap.IapResult
import com.gaa.sdk.iap.ProductDetail
import com.gaa.sdk.iap.ProductDetailsParams
import com.gaa.sdk.iap.PurchaseClient
import com.gaa.sdk.iap.PurchaseClient.ProductType
import com.gaa.sdk.iap.PurchaseClient.ResponseCode
import com.gaa.sdk.iap.PurchaseClientStateListener
import com.gaa.sdk.iap.PurchaseData
import com.gaa.sdk.iap.PurchaseFlowParams
import java.text.NumberFormat
import java.util.Currency
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The purchase through ONE store. */
class OneStoreBilling(app: Application) : Billing {

    override val state = MutableStateFlow(BillingState())
    private var connecting = false

    private val client = PurchaseClient.newBuilder(app)
        .setListener { result, purchases ->
            when {
                result.isSuccess -> purchases?.let(::read)
                result.responseCode == ResponseCode.RESULT_ITEM_ALREADY_OWNED -> queryPurchases()
            }
        }
        .build()

    override fun refresh() {
        if (client.isReady) return query()
        if (connecting) return
        connecting = true
        client.startConnection(object : PurchaseClientStateListener {
            override fun onSetupFinished(result: IapResult) {
                connecting = false
                if (result.isSuccess) query()
            }

            override fun onServiceDisconnected() {
                connecting = false
            }
        })
    }

    private fun query() {
        queryPurchases()
        client.queryProductDetailsAsync(
            ProductDetailsParams.newBuilder()
                .setProductIdList(listOf(REMOVE_ADS))
                .setProductType(ProductType.INAPP)
                .build()
        ) { result, found ->
            if (!result.isSuccess) return@queryProductDetailsAsync
            state.update { it.copy(price = found?.firstOrNull()?.let(::format)) }
        }
    }

    /** The store gives a bare number and the currency apart. */
    private fun format(product: ProductDetail): String = runCatching {
        NumberFormat.getCurrencyInstance()
            .apply { currency = Currency.getInstance(product.priceCurrencyCode) }
            .format(product.priceAmountMicros.toLong() / 1_000_000.0)
    }.getOrElse { "${product.price} ${product.priceCurrencyCode}" }

    private fun queryPurchases() {
        client.queryPurchasesAsync(ProductType.INAPP) { result, purchases ->
            if (result.isSuccess) read(purchases.orEmpty())
        }
    }

    private fun read(purchases: List<PurchaseData>) {
        val paid = purchases.filter {
            it.productId == REMOVE_ADS && it.purchaseState == PurchaseData.PurchaseState.PURCHASED
        }
        state.update { it.copy(owned = paid.isNotEmpty()) }
        // The store gives the money back after three days if the app does not confirm it.
        paid.filterNot { it.isAcknowledged }.forEach {
            client.acknowledgeAsync(
                AcknowledgeParams.newBuilder().setPurchaseData(it).build()
            ) { _, _ -> /* If it fails, the next opening tries again. */ }
        }
    }

    override fun buy(activity: ComponentActivity) {
        if (!client.isReady) return refresh()
        val result = client.launchPurchaseFlow(
            activity,
            PurchaseFlowParams.newBuilder()
                .setProductId(REMOVE_ADS)
                .setProductType(ProductType.INAPP)
                .build()
        )
        when (result.responseCode) {
            // Both open a window of the store; afterwards the user taps the button again.
            ResponseCode.RESULT_NEED_LOGIN -> client.launchLoginFlowAsync(activity) { refresh() }
            ResponseCode.RESULT_NEED_UPDATE -> client.launchUpdateOrInstallFlow(activity) { refresh() }
        }
    }
}
