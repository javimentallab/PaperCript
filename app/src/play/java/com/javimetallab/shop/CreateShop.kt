package com.javimetallab.shop

import android.app.Application

/** Google Play: ads from AdMob, purchase through Google. */
fun createShop(app: Application, adUnit: String): Shop =
    StoreShop(app, AdMobOpening(app, adUnit), PlayBilling(app))
