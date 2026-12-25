package com.javimetallab.shop

import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.huawei.hms.ads.AdListener
import com.huawei.hms.ads.AdParam
import com.huawei.hms.ads.ContentClassification
import com.huawei.hms.ads.HwAds
import com.huawei.hms.ads.InterstitialAd
import com.huawei.hms.ads.NonPersonalizedAd
import com.huawei.hms.ads.consent.bean.AdProvider
import com.huawei.hms.ads.consent.constant.ConsentStatus
import com.huawei.hms.ads.consent.inter.Consent
import com.huawei.hms.ads.consent.inter.ConsentUpdateListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The texts of the questions, which are resources of each app. [buy] takes the price. */
class ConsentTexts(
    val title: Int,
    val offerTitle: Int,
    val offer: Int,
    val buy: Int,
    val withAds: Int,
    val explanation: Int,
    val personalised: Int,
    val notPersonalised: Int
)

/**
 * Full-screen ads from Huawei's Petal Ads. The library is the light one, which leaves the
 * work to the HMS Core of the phone: the other asks for permission to install apps and to
 * see the installed ones. Without HMS Core there is simply no ad.
 */
class PetalOpening(
    private val app: Application,
    private val adUnit: String,
    private val texts: ConsentTexts,
    private val billing: Billing
) : OpeningAds {

    private class Answer(val status: ConsentStatus, val needed: Boolean, val providers: List<AdProvider>)

    private val consent = Consent.getInstance(app)

    /** The user's own answer, for the days Huawei does not reply in time. */
    private val prefs = app.getSharedPreferences("ads", Context.MODE_PRIVATE)
    private var providers = emptyList<AdProvider>()
    private var initialised = false

    override val choices = MutableStateFlow(false)

    override suspend fun show(activity: ComponentActivity, wanted: () -> Boolean) {
        val personalised = askConsent(activity, wanted) ?: return
        if (!wanted()) return
        val ad = withTimeoutOrNull(AD_MS) { load(activity, personalised) } ?: return
        // The user may have left meanwhile: an ad must not jump over another app.
        if (!wanted() || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val closed = CompletableDeferred<Unit>()
        ad.adListener = object : AdListener() {
            override fun onAdClosed() { closed.complete(Unit) }
            override fun onAdFailed(errorCode: Int) { closed.complete(Unit) }
        }
        ad.show(activity)
        untilClosed(activity, closed)
    }

    /**
     * Whether the ads may be personalised. Null: no ad at all, because the ones that are not
     * personalised use the phone's identifier too, and nobody has agreed to that yet.
     */
    private suspend fun askConsent(activity: ComponentActivity, wanted: () -> Boolean): Boolean? {
        val answer = withTimeoutOrNull(CONSENT_MS) { update() } ?: return remembered()
        if (!answer.needed) return true
        providers = answer.providers
        choices.value = true
        if (answer.status != ConsentStatus.UNKNOWN) {
            return (answer.status == ConsentStatus.PERSONALIZED).also(::remember)
        }
        // Never asked, or the list of companies has changed: an earlier answer is no good.
        prefs.edit().remove(PERSONALISED).apply()
        if (!offerPurchase(activity) || !wanted()) return null
        // The user can take as long as they like to read it.
        val chosen = CompletableDeferred<Boolean?>()
        ask(activity) { chosen.complete(it) }
        return chosen.await()
    }

    /**
     * Before asking about the ads, the way to have none. True: go on to the question about them.
     * Without a price there is nothing to offer, and the question comes straight away.
     */
    private suspend fun offerPurchase(activity: ComponentActivity): Boolean {
        val price = withTimeoutOrNull(PRICE_MS) {
            billing.state.mapNotNull { it.price }.first()
        } ?: return true
        if (activity.isFinishing || activity.isDestroyed) return false
        val answered = CompletableDeferred<Boolean>()
        var withAds = false
        AlertDialog.Builder(activity)
            .setTitle(texts.offerTitle)
            .setMessage(texts.offer)
            // No ad this time. If the purchase is not completed, the next opening asks again.
            .setPositiveButton(activity.getString(texts.buy, price)) { _, _ -> billing.buy(activity) }
            .setNegativeButton(texts.withAds) { _, _ -> withAds = true }
            .setCancelable(false)
            .setOnDismissListener { answered.complete(withAds) }
            .show()
        return answered.await()
    }

    private fun remember(personalised: Boolean) =
        prefs.edit().putBoolean(PERSONALISED, personalised).apply()

    private fun remembered(): Boolean? {
        if (!prefs.contains(PERSONALISED)) return null
        // Whoever has answered can always change their mind.
        choices.value = true
        return prefs.getBoolean(PERSONALISED, false)
    }

    private suspend fun update(): Answer? {
        val updated = CompletableDeferred<Answer?>()
        consent.requestConsentUpdate(object : ConsentUpdateListener {
            override fun onSuccess(status: ConsentStatus, needed: Boolean, found: List<AdProvider>?) {
                updated.complete(Answer(status, needed, found.orEmpty()))
            }

            override fun onFail(reason: String?) { updated.complete(null) }
        })
        return updated.await()
    }

    /**
     * Huawei has no form of its own. The law wants both answers to be equally easy. [chosen]
     * gets null if the question goes away without one.
     */
    private fun ask(activity: ComponentActivity, chosen: (Boolean?) -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return chosen(null)
        val text = SpannableStringBuilder(activity.getString(texts.explanation))
        providers.forEach { provider ->
            text.append("\n\n")
            val start = text.length
            text.append(provider.name)
            text.setSpan(URLSpan(provider.privacyPolicyUrl), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        var answer: Boolean? = null
        fun choose(personalised: Boolean) {
            answer = personalised
            remember(personalised)
            consent.setConsentStatus(
                if (personalised) ConsentStatus.PERSONALIZED else ConsentStatus.NON_PERSONALIZED
            )
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(texts.title)
            .setMessage(text)
            .setPositiveButton(texts.personalised) { _, _ -> choose(true) }
            .setNegativeButton(texts.notPersonalised) { _, _ -> choose(false) }
            .setCancelable(false)
            .create()
        // Also when the system takes it away, so that nobody is left waiting for the answer.
        dialog.setOnDismissListener { chosen(answer) }
        dialog.show()
        dialog.findViewById<TextView>(android.R.id.message)?.movementMethod = LinkMovementMethod.getInstance()
    }

    override fun showChoices(activity: ComponentActivity) {
        activity.lifecycleScope.launch {
            // Huawei did not reply when the app was opened: the list of companies is missing.
            if (providers.isEmpty()) {
                withTimeoutOrNull(CONSENT_MS) { update() }?.let { providers = it.providers }
            }
            ask(activity) {}
        }
    }

    private suspend fun load(activity: ComponentActivity, personalised: Boolean): InterstitialAd? {
        if (!initialised) {
            initialised = true
            HwAds.init(app)
        }
        HwAds.setRequestOptions(
            HwAds.getRequestOptions().toBuilder()
                .setNonPersonalizedAd(
                    if (personalised) NonPersonalizedAd.ALLOW_ALL
                    else NonPersonalizedAd.ALLOW_NON_PERSONALIZED
                )
                // The app is rated for all ages, so its ads have to be too.
                .setAdContentClassification(ContentClassification.AD_CONTENT_CLASSIFICATION_W)
                .build()
        )
        val loaded = CompletableDeferred<InterstitialAd?>()
        val ad = InterstitialAd(activity)
        ad.adId = adUnit
        ad.adListener = object : AdListener() {
            override fun onAdLoaded() { loaded.complete(ad) }
            override fun onAdFailed(errorCode: Int) { loaded.complete(null) }
        }
        ad.loadAd(AdParam.Builder().build())
        return loaded.await()
    }

    private companion object {
        const val PERSONALISED = "personalised"

        /** Longest wait for each step, so that a bad network never keeps the user out. */
        const val CONSENT_MS = 3_000L
        const val PRICE_MS = 2_000L
        const val AD_MS = 3_000L
    }
}
