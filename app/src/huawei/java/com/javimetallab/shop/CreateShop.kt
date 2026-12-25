package com.javimetallab.shop

import android.app.Application
import com.javimetallab.papercript.R

/** AppGallery: ads from Petal Ads, purchase through Huawei. Neither where there are no ads. */
fun createShop(app: Application, adUnit: String): Shop {
    if (withoutPetalAds(app)) return EmptyShop()
    val texts = ConsentTexts(
        title = R.string.ad_choices,
        offerTitle = R.string.ads_offer_title,
        offer = R.string.ads_offer_text,
        buy = R.string.remove_ads,
        withAds = R.string.ads_offer_continue,
        explanation = R.string.ads_consent_text,
        personalised = R.string.ads_personalised,
        notPersonalised = R.string.ads_not_personalised
    )
    val billing = HuaweiBilling(app)
    return StoreShop(app, PetalOpening(app, adUnit, texts, billing), billing)
}
