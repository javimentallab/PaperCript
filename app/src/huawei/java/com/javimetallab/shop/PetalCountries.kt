package com.javimetallab.shop

import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import androidx.activity.ComponentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/**
 * Where Petal Ads gives no ads to phones of other brands unless a consent manager registered in
 * IAB's TCF has asked the user, and this app has none. It is the list of the library 3.4.92.300.
 */
private const val COUNTRIES =
    "AD,AL,AT,AU,BA,BE,BG,BQ,CA,CH,CY,CZ,DE,DK,EE,ES,FI,FO,FR,GB,GI,GL,GR,HR,HU,IE,IL,IS,IT,LI," +
        "LT,LU,LV,MC,MD,ME,MK,MT,NL,NO,NZ,PL,PT,RO,RS,SE,SI,SK,SM,SX,TR,UA,VC"

/** Whether there will never be an ad on this phone, and so nothing to ask or to sell either. */
fun withoutPetalAds(context: Context): Boolean = withoutPetalAds(
    makers = listOf(Build.MANUFACTURER, Build.BRAND),
    countries = listOf(
        context.getSystemService(TelephonyManager::class.java)?.simCountryIso,
        Locale.getDefault().country
    )
)

internal fun withoutPetalAds(makers: List<String?>, countries: List<String?>): Boolean {
    if (makers.any { it.equals("HUAWEI", ignoreCase = true) }) return false
    val listed = COUNTRIES.split(",")
    return countries.any { it?.uppercase(Locale.ROOT) in listed }
}

/** No ads and nothing to buy. */
class EmptyShop : Shop {
    override val opening = MutableStateFlow(false)
    override val price = MutableStateFlow<String?>(null)
    override val pending = MutableStateFlow(false)
    override val adChoices = MutableStateFlow(false)
    override fun open(activity: ComponentActivity, showAd: Boolean) = Unit
    override fun buy(activity: ComponentActivity) = Unit
    override fun showAdChoices(activity: ComponentActivity) = Unit
}
