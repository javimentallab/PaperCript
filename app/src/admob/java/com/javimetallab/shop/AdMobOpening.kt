package com.javimetallab.shop

import android.app.Application
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** App open ads from AdMob, after Google's consent form where the law asks for it. */
class AdMobOpening(private val app: Application, private val adUnit: String) : OpeningAds {

    private val consent = UserMessagingPlatform.getConsentInformation(app)
    private var initialised = false

    override val choices = MutableStateFlow(false)

    override suspend fun show(activity: ComponentActivity, wanted: () -> Boolean) {
        askConsent(activity)
        if (!wanted() || !consent.canRequestAds()) return
        val ad = withTimeoutOrNull(AD_MS) {
            initialise()
            load()
        } ?: return
        // The user may have left meanwhile: an ad must not jump over another app.
        if (!wanted() || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        present(ad, activity)
    }

    private suspend fun askConsent(activity: ComponentActivity) {
        val updated = CompletableDeferred<Unit>()
        consent.requestConsentInfoUpdate(
            activity,
            ConsentRequestParameters.Builder().build(),
            { updateChoices(); updated.complete(Unit) },
            { updated.complete(Unit) }
        )
        // Answered on an earlier day: no need to wait for the network.
        if (consent.canRequestAds()) return
        withTimeoutOrNull(CONSENT_MS) { updated.await() } ?: return

        val answered = CompletableDeferred<Unit>()
        UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { answered.complete(Unit) }
        // The user can take as long as they like to read it. What has a limit is the form
        // taking too long to appear: until it does, the focus stays with our window.
        var loadingSince = SystemClock.elapsedRealtime()
        while (!answered.isCompleted && !activity.isDestroyed) {
            withTimeoutOrNull(POLL_MS) { answered.await() }
            val now = SystemClock.elapsedRealtime()
            if (!activity.hasWindowFocus()) loadingSince = now
            else if (now - loadingSince > FORM_MS) break
        }
        updateChoices()
    }

    private fun updateChoices() {
        choices.value = consent.privacyOptionsRequirementStatus ==
            ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
    }

    override fun showChoices(activity: ComponentActivity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { updateChoices() }
    }

    private suspend fun initialise() {
        if (initialised) return
        initialised = true
        withContext(Dispatchers.IO) {
            // The app is rated for all ages, so its ads have to be too.
            MobileAds.setRequestConfiguration(
                RequestConfiguration.Builder()
                    .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_G)
                    .build()
            )
            MobileAds.initialize(app)
        }
    }

    private suspend fun load(): AppOpenAd? {
        val loaded = CompletableDeferred<AppOpenAd?>()
        AppOpenAd.load(app, adUnit, AdRequest.Builder().build(), object : AppOpenAd.AppOpenAdLoadCallback() {
            override fun onAdLoaded(ad: AppOpenAd) { loaded.complete(ad) }
            override fun onAdFailedToLoad(error: LoadAdError) { loaded.complete(null) }
        })
        return loaded.await()
    }

    private suspend fun present(ad: AppOpenAd, activity: ComponentActivity) {
        val closed = CompletableDeferred<Unit>()
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() { closed.complete(Unit) }
            override fun onAdFailedToShowFullScreenContent(error: AdError) { closed.complete(Unit) }
        }
        ad.show(activity)
        untilClosed(activity, closed)
    }

    private companion object {
        /** Longest wait for each step, so that a bad network never keeps the user out. */
        const val CONSENT_MS = 3_000L
        const val FORM_MS = 4_000L
        const val AD_MS = 3_000L
        const val POLL_MS = 250L
    }
}
