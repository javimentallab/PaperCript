package com.javimetallab.shop

import android.app.Application

/** ONE store: ads from AdMob, purchase through ONE store. */
fun createShop(app: Application, adUnit: String): Shop =
    StoreShop(app, AdMobOpening(app, adUnit), OneStoreBilling(app))
