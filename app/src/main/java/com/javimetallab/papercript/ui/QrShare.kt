package com.javimetallab.papercript.ui

import android.widget.Toast
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.javimetallab.papercript.R
import com.javimetallab.papercript.qr.QrImageFiles
import kotlinx.coroutines.launch

/**
 * Returns a function that writes a card's QR to an image and opens the system
 * share sheet with it, plus whether that is in progress.
 */
@Composable
fun rememberQrSharer(): Pair<(label: String, code: String) -> Unit, Boolean> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val chooserTitle = stringResource(R.string.share_qr_title)
    val failed = stringResource(R.string.share_qr_failed)

    val share: (String, String) -> Unit = { label, code ->
        if (!busy) {
            busy = true
            scope.launch {
                try {
                    val intent = QrImageFiles.shareIntent(context, label, code, chooserTitle)
                    context.startActivity(intent)
                } catch (e: Exception) {
                    // IOException writing the PNG, or no app able to receive it.
                    Toast.makeText(
                        context,
                        failed.format(e.message ?: e::class.java.simpleName),
                        Toast.LENGTH_LONG
                    ).show()
                } finally {
                    busy = false
                }
            }
        }
    }
    return share to busy
}

/** "Share QR as image", for a card whose code is already known. */
@Composable
fun ShareQrButton(label: String, code: String, modifier: Modifier = Modifier) {
    val (share, busy) = rememberQrSharer()
    OutlinedButton(
        onClick = { share(label, code) },
        enabled = !busy,
        modifier = modifier
    ) {
        Icon(Icons.Filled.Share, contentDescription = null)
        Text(stringResource(R.string.share_qr), Modifier.padding(start = 8.dp))
    }
}
