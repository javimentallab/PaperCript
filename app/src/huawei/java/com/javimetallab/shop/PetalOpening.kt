package com.javimetallab.shop

import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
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
 * Full-screen ads from Huawei's Petal Ads. The library is the complete one: the light one
 * refuses to work on phones of other brands, which can have AppGallery too. The permissions
 * it asks for, to install apps and to see the installed ones, are removed in the manifest.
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
        val builder = AlertDialog.Builder(activity).setTitle(texts.title).setCancelable(false)
        val dialog = builder.create()
        dialog.setView(question(builder.context, text) { choose(it); dialog.dismiss() })
        // Also when the system takes it away, so that nobody is left waiting for the answer.
        dialog.setOnDismissListener { chosen(answer) }
        dialog.show()
    }

    /**
     * The text and, always in full view below it, the two answers. The dialog's own buttons
     * will not do: with a list this long it cuts the second one off.
     */
    private fun question(context: Context, text: CharSequence, choose: (Boolean) -> Unit) =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val side = (24 * resources.displayMetrics.density).toInt()
            val message = TextView(context, null, 0, android.R.style.TextAppearance_DeviceDefault_Medium)
            message.text = text
            message.movementMethod = LinkMovementMethod.getInstance()
            message.setPadding(side, side / 3, side, side / 3)
            // With a weight it is the text that shrinks and scrolls, not the buttons.
            addView(ScrollView(context).apply { addView(message) }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
            listOf(texts.personalised to true, texts.notPersonalised to false).forEach { (label, value) ->
                val button = Button(context, null, android.R.attr.buttonBarButtonStyle)
                button.setText(label)
                button.setOnClickListener { choose(value) }
                addView(button, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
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
        forgetStoredAd()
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

    /**
     * Makes the library ask for a new ad every time. Otherwise it shows the one it kept from the
     * last opening, often without its picture, and then cannot fetch it: it checks the picture
     * against a hash that it does not have, and the user is left with a black screen. The
     * library turns this setting on again with each reply.
     */
    private fun forgetStoredAd() =
        app.createDeviceProtectedStorageContext()
            .getSharedPreferences("HiAd_sp_${app.packageName}", Context.MODE_PRIVATE)
            .edit().putBoolean("insreCacheAdEnable", false).apply()

    private companion object {
        const val PERSONALISED = "personalised"

        /** Longest wait for each step, so that a bad network never keeps the user out. */
        const val CONSENT_MS = 3_000L
        const val PRICE_MS = 2_000L
        /** More than the rest: the picture of the ad is downloaded within it. */
        const val AD_MS = 5_000L
    }
}
