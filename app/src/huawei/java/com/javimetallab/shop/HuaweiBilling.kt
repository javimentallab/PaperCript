package com.javimetallab.shop

import android.app.Application
import android.content.pm.PackageManager
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import com.huawei.hms.iap.Iap
import com.huawei.hms.iap.IapApiException
import com.huawei.hms.iap.IapClient.PriceType
import com.huawei.hms.iap.entity.InAppPurchaseData
import com.huawei.hms.iap.entity.OrderStatusCode
import com.huawei.hms.iap.entity.OwnedPurchasesReq
import com.huawei.hms.iap.entity.ProductInfoReq
import com.huawei.hms.iap.entity.PurchaseIntentReq
import com.huawei.hms.support.api.client.Status
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The purchase through Huawei. */
class HuaweiBilling(private val app: Application) : Billing {

    override val state = MutableStateFlow(BillingState())
    private val client = Iap.getIapClient(app)

    /** The public key Huawei signs this app's purchases with. Empty in debug builds. */
    private val key: String = app.packageManager
        .getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
        .metaData?.getString("com.javimetallab.shop.IAP_KEY").orEmpty()

    override fun refresh() {
        queryPurchases()
        val wanted = ProductInfoReq().apply {
            priceType = PriceType.IN_APP_NONCONSUMABLE
            productIds = listOf(REMOVE_ADS)
        }
        client.obtainProductInfo(wanted).addOnSuccessListener { found ->
            state.update { it.copy(price = found.productInfoList?.firstOrNull()?.price) }
        }
    }

    private fun queryPurchases() {
        val wanted = OwnedPurchasesReq().apply { priceType = PriceType.IN_APP_NONCONSUMABLE }
        client.obtainOwnedPurchases(wanted).addOnSuccessListener { found ->
            val signatures = found.inAppSignature.orEmpty()
            val paid = found.inAppPurchaseDataList.orEmpty().filterIndexed { i, data ->
                signed(data, signatures.getOrNull(i)) && runCatching {
                    val purchase = InAppPurchaseData(data)
                    purchase.productId == REMOVE_ADS && purchase.purchaseState == PAID
                }.getOrDefault(false)
            }
            state.update { it.copy(owned = paid.isNotEmpty()) }
        }
    }

    private fun signed(data: String, signature: String?): Boolean {
        if (key.isEmpty()) return true
        return runCatching {
            Signature.getInstance("SHA256withRSA").run {
                initVerify(
                    KeyFactory.getInstance("RSA")
                        .generatePublic(X509EncodedKeySpec(Base64.decode(key, Base64.DEFAULT)))
                )
                update(data.toByteArray())
                verify(Base64.decode(signature, Base64.DEFAULT))
            }
        }.getOrDefault(false)
    }

    override fun buy(activity: ComponentActivity) {
        val wanted = PurchaseIntentReq().apply {
            productId = REMOVE_ADS
            priceType = PriceType.IN_APP_NONCONSUMABLE
        }
        client.createPurchaseIntent(wanted)
            .addOnSuccessListener { open(activity, it.status) }
            .addOnFailureListener { error ->
                val status = (error as? IapApiException)?.status
                // Without an account, Huawei's sign-in opens; afterwards the user taps again.
                if (status?.statusCode == OrderStatusCode.ORDER_HWID_NOT_LOGIN) open(activity, status)
                // Bought before, on another phone for instance: read it from the store.
                else refresh()
            }
    }

    /** Opens a window of the store and, whatever happens in it, asks for the purchases after. */
    private fun open(activity: ComponentActivity, status: Status) {
        val window = status.resolution ?: return
        if (activity.isDestroyed) return
        activity.activityResultRegistry
            .register("shop", activity, StartIntentSenderForResult()) { refresh() }
            .launch(IntentSenderRequest.Builder(window.intentSender).build())
    }

    private companion object {
        const val PAID = 0
    }
}
