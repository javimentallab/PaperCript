package com.javimetallab.shop

import android.app.Application
import androidx.activity.ComponentActivity
import kotlinx.coroutines.flow.StateFlow

/**
 * What the builds for the stores add: an ad when the app is opened, and a single purchase
 * that removes it for good. The "libre" build (GitHub, F-Droid) has neither: its [createShop]
 * returns an empty one and none of the libraries for ads or payments are in it.
 */
interface Shop {
    /** The app waits behind the opening screen: the ad is loading or being shown. */
    val opening: StateFlow<Boolean>

    /** Price of removing the ads, as the store writes it. Null: nothing to offer right now. */
    val price: StateFlow<String?>

    /** Paid, but the store has not confirmed the payment yet. */
    val pending: StateFlow<Boolean>

    /** The law of the user's country asks for a way back to the consent form. */
    val adChoices: StateFlow<Boolean>

    /** Call it from onCreate. With [showAd] false, only the purchase is checked. */
    fun open(activity: ComponentActivity, showAd: Boolean)

    fun buy(activity: ComponentActivity)

    fun showAdChoices(activity: ComponentActivity)
}

private var instance: Shop? = null

/** One per process, so that turning the phone does not start a second ad. Main thread only. */
fun shop(app: Application, adUnit: String): Shop =
    instance ?: createShop(app, adUnit).also { instance = it }
