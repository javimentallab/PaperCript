package com.javimetallab.shop

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Id of the one-time product, the same in every store. */
const val REMOVE_ADS = "remove_ads"

/** One ad network. */
interface OpeningAds {
    val choices: StateFlow<Boolean>

    /**
     * Shows one ad and returns when it is closed, or as soon as it is clear that there will be
     * none. It never keeps the user waiting for long: see the limits in each network.
     */
    suspend fun show(activity: ComponentActivity, wanted: () -> Boolean)

    fun showChoices(activity: ComponentActivity)
}

/** What one store knows about the purchase. */
data class BillingState(
    /** Null until the store has answered: no answer is not the same as "not bought". */
    val owned: Boolean? = null,
    val pending: Boolean = false,
    val price: String? = null
)

interface Billing {
    val state: StateFlow<BillingState>

    /** Asks the store again. Harmless to call every time the app is opened. */
    fun refresh()

    fun buy(activity: ComponentActivity)
}

class StoreShop(
    app: Application,
    private val ads: OpeningAds,
    private val billing: Billing
) : Shop {

    private val scope = MainScope()
    private val adFree = AdFree(app)

    override val opening = MutableStateFlow(false)
    override val adChoices: StateFlow<Boolean> =
        combine(ads.choices, adFree.value) { choices, free -> choices && !free }
            .stateIn(scope, SharingStarted.Eagerly, false)
    override val pending: StateFlow<Boolean> =
        billing.state.map { it.pending }.stateIn(scope, SharingStarted.Eagerly, false)
    override val price: StateFlow<String?> =
        combine(billing.state, adFree.value) { state, free ->
            state.price.takeUnless { free || state.pending }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            billing.state.collect { state -> state.owned?.let(adFree::purchased) }
        }
    }

    override fun open(activity: ComponentActivity, showAd: Boolean) {
        billing.refresh()
        if (!showAd || opening.value || adFree.value.value) return
        opening.value = true
        scope.launch {
            try {
                ads.show(activity) { !adFree.value.value }
            } finally {
                opening.value = false
            }
        }
    }

    override fun buy(activity: ComponentActivity) = billing.buy(activity)

    override fun showAdChoices(activity: ComponentActivity) = ads.showChoices(activity)
}

/**
 * Whether this phone is free of ads: because the purchase was made, or because the app was
 * already here when it was still a paid one. Kept on the phone, so it also holds offline.
 */
private class AdFree(app: Application) {

    private val prefs = app.getSharedPreferences("shop", Context.MODE_PRIVATE)

    init {
        // Decided once, the first time a version with ads runs: an app that has been updated
        // was installed before, and so it was paid for.
        if (!prefs.contains(EARLIER)) {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            prefs.edit().putBoolean(EARLIER, info.firstInstallTime != info.lastUpdateTime).apply()
        }
    }

    private val earlier = prefs.getBoolean(EARLIER, false)

    val value = MutableStateFlow(earlier || prefs.getBoolean(OWNED, false))

    /** False too: a refunded purchase brings the ads back. */
    fun purchased(owned: Boolean) {
        prefs.edit().putBoolean(OWNED, owned).apply()
        value.value = earlier || owned
    }

    private companion object {
        const val EARLIER = "earlier"
        const val OWNED = "owned"
    }
}
