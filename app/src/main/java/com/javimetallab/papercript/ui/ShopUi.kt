package com.javimetallab.papercript.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.javimetallab.papercript.BuildConfig
import com.javimetallab.papercript.R
import com.javimetallab.shop.shop

/** What is behind the ad while it loads. */
@Composable
fun OpeningScreen() {
    Surface(Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }
}

/** The purchase that removes the ads. Nothing at all in the build without them. */
@Composable
fun RemoveAds(modifier: Modifier = Modifier) {
    val activity = LocalContext.current as? ComponentActivity ?: return
    val shop = shop(activity.applicationContext as Application, BuildConfig.AD_UNIT)
    val price by shop.price.collectAsStateWithLifecycle()
    val pending by shop.pending.collectAsStateWithLifecycle()
    val adChoices by shop.adChoices.collectAsStateWithLifecycle()
    if (price == null && !pending && !adChoices) return

    Column(modifier) {
        price?.let {
            TextButton(onClick = { shop.buy(activity) }) {
                Text(stringResource(R.string.remove_ads, it))
            }
        }
        if (pending) {
            Text(
                stringResource(R.string.purchase_pending),
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (adChoices) {
            TextButton(onClick = { shop.showAdChoices(activity) }) {
                Text(stringResource(R.string.ad_choices), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
