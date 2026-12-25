package com.javimetallab.shop

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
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
        }.addOnFailureListener { error ->
            // Huawei gives no price without an account. Its name in the place of the price
            // says what comes first: the button opens the sign-in.
            if (signedOut(error)) state.update { it.copy(price = ACCOUNT) }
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
                // Without an account, Huawei's sign-in opens; afterwards the user taps again.
                if (signedOut(error)) signIn(activity)
                // Bought before, on another phone for instance: read it from the store.
                else refresh()
            }
    }

    private fun signedOut(error: Exception) =
        (error as? IapApiException)?.statusCode == OrderStatusCode.ORDER_HWID_NOT_LOGIN

    /** This is the only question that Huawei answers with its sign-in window. */
    private fun signIn(activity: ComponentActivity) {
        client.isEnvReady.addOnFailureListener { error ->
            (error as? IapApiException)?.status?.let { open(activity, it) }
        }
    }

    /** The windows of the store come in one of two ways, depending on the phone's HMS Core. */
    private fun open(activity: ComponentActivity, status: Status) {
        val window: Intent? = status.resolutionIntent
        val pending = status.resolution
        when {
            activity.isDestroyed -> return
            window != null -> launch(activity, StartActivityForResult(), window)
            pending != null -> launch(
                activity,
                StartIntentSenderForResult(),
                IntentSenderRequest.Builder(pending.intentSender).build()
            )
        }
    }

    /** Whatever happens in the window, asks for the purchases after. */
    private fun <I> launch(
        activity: ComponentActivity,
        contract: ActivityResultContract<I, ActivityResult>,
        window: I
    ) {
        // Without the activity as owner, which only admits this before it starts.
        var launcher: ActivityResultLauncher<I>? = null
        launcher = activity.activityResultRegistry.register("shop", contract) {
            launcher?.unregister()
            refresh()
        }
        launcher.launch(window)
    }

    private companion object {
        const val PAID = 0
        const val ACCOUNT = "HUAWEI ID"
    }
}
