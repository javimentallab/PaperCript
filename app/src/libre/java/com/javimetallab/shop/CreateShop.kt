package com.javimetallab.shop

import android.app.Application
import androidx.activity.ComponentActivity
import kotlinx.coroutines.flow.MutableStateFlow

/** No ads and nothing to buy. */
@Suppress("UNUSED_PARAMETER")
fun createShop(app: Application, adUnit: String): Shop = object : Shop {
    override val opening = MutableStateFlow(false)
    override val price = MutableStateFlow<String?>(null)
    override val pending = MutableStateFlow(false)
    override val adChoices = MutableStateFlow(false)
    override fun open(activity: ComponentActivity, showAd: Boolean) = Unit
    override fun buy(activity: ComponentActivity) = Unit
    override fun showAdChoices(activity: ComponentActivity) = Unit
}
