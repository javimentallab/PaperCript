package com.javimetallab.papercript.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.javimetallab.papercript.R
import com.javimetallab.papercript.autofill.DecryptedForFill
import com.javimetallab.papercript.crypto.SecretCodec
import com.javimetallab.papercript.qr.QrCodec
import com.javimetallab.papercript.qr.QrImage
import com.javimetallab.papercript.qr.QrImageFiles
import com.javimetallab.papercript.security.SecureClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * QR -> master password -> password.
 *
 * The QR is the normal path: it carries error correction, so it either decodes
 * whole and correct or not at all. The 32-key keypad is the rescue for a card
 * whose QR is damaged.
 */
@Composable
fun DecryptScreen(
    hasCameraPermission: Boolean,
    onRequestCamera: () -> Unit,
    modifier: Modifier = Modifier,
    // Set when opened from autofill: the password goes there instead of on screen.
    onFill: ((String) -> Unit)? = null
) {
    var scanningQr by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var cursor by remember { mutableIntStateOf(0) }
    // Informational only: comes from the QR so you know which card you scanned.
    var scannedLabel by remember { mutableStateOf("") }
    var master by remember { mutableStateOf("") }
    var password by remember { mutableStateOf<String?>(null) }
    // The result is stored, not a message: the text is resolved further down,
    // inside the composable, which is where resources can be read.
    var failure by remember { mutableStateOf<SecretCodec.DecryptResult?>(null) }
    var working by remember { mutableStateOf(false) }
    var scanNotice by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()

    val qrNotice = stringResource(R.string.read_from_qr)
    val imageNotice = stringResource(R.string.read_from_image)
    val imageNoQr = stringResource(R.string.image_no_qr)
    val imageNotOurs = stringResource(R.string.qr_not_ours)
    val imageOpenFailed = stringResource(R.string.image_open_failed)
    val noLabel = stringResource(R.string.no_label)
    val context = LocalContext.current

    // Reading a QR from an image (one received by chat, a screenshot...).
    var readingImage by remember { mutableStateOf(false) }
    var imageError by remember { mutableStateOf<String?>(null) }
    // Several cards in one image: the user picks, as with the camera, rather
    // than the app taking whichever it found first.
    var imageChoices by remember { mutableStateOf<List<QrCodec.Parsed>>(emptyList()) }

    // Same reason as on the encrypt screen: the result appears below the visible
    // edge and it looks as if nothing happened.
    val scrollState = rememberScrollState()
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(password) {
        if (password != null) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    fun useCard(qrLabel: String, qrCode: String, notice: String) {
        code = qrCode
        cursor = 0
        scannedLabel = qrLabel
        scanNotice = notice
        password = null
        failure = null
        imageError = null
    }

    // The system photo picker: no storage permission, and the app sees only
    // the image the user picks. Below Android 13 without the backported picker,
    // it falls back to the document picker, still without a permission.
    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            readingImage = true
            imageError = null
            try {
                val texts = QrImageFiles.readQrTexts(context, uri)
                val cards = QrImage.cards(texts)
                when {
                    cards.size == 1 -> useCard(cards[0].label, cards[0].code, imageNotice)
                    cards.size > 1 -> imageChoices = cards
                    texts.isNotEmpty() -> imageError = imageNotOurs
                    else -> imageError = imageNoQr
                }
            } catch (_: Exception) {
                // Not an image, a format the system cannot decode, or a file
                // that went away. OutOfMemoryError is not caught: images are
                // already scaled down to a size that fits.
                imageError = imageOpenFailed
            } finally {
                readingImage = false
            }
        }
    }

    if (imageChoices.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { imageChoices = emptyList() },
            title = { Text(stringResource(R.string.image_pick_card)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    imageChoices.forEach { card ->
                        TextButton(
                            onClick = {
                                useCard(card.label, card.code, imageNotice)
                                imageChoices = emptyList()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(card.label.ifEmpty { noLabel })
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { imageChoices = emptyList() }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (scanningQr) {
        QrScanScreen(
            onResult = { qrLabel, qrCode ->
                useCard(qrLabel, qrCode, qrNotice)
                scanningQr = false
            },
            onCancel = { scanningQr = false },
            modifier = modifier
        )
        return
    }

    fun invalidate() {
        if (password != null) DecryptedForFill.clear()
        password = null
        failure = null
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.decrypt_title), style = MaterialTheme.typography.headlineMedium)

        // The QR comes first because it is the reliable path: it either reads
        // correctly or not at all, with no half-readings to review.
        Button(
            onClick = { if (hasCameraPermission) scanningQr = true else onRequestCamera() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (hasCameraPermission) stringResource(R.string.scan_qr_button)
                else stringResource(R.string.grant_camera)
            )
        }

        // For a card QR that arrives as an image, e.g. sent by chat.
        OutlinedButton(
            onClick = {
                pickImage.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            enabled = !readingImage,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (readingImage) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(end = 12.dp).size(18.dp),
                    strokeWidth = 2.dp
                )
            } else {
                Icon(Icons.Filled.Image, contentDescription = null)
            }
            Text(stringResource(R.string.read_qr_image), Modifier.padding(start = 8.dp))
        }

        imageError?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        scanNotice?.let {
            Text(it, style = MaterialTheme.typography.bodySmall)
        }

        CodeEntry(
            value = code,
            cursor = cursor,
            onValueChange = { newValue, newCursor ->
                code = newValue
                cursor = newCursor
                invalidate()
            }
        )

        if (code.isNotEmpty() && !SecretCodec.looksComplete(code)) {
            Text(
                stringResource(R.string.looks_incomplete),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        HorizontalDivider()

        if (scannedLabel.isNotEmpty()) {
            Text(
                stringResource(R.string.card_named, scannedLabel),
                style = MaterialTheme.typography.titleMedium
            )
        }

        SecretField(
            value = master,
            onValueChange = { master = it; invalidate() },
            label = stringResource(R.string.master_field)
        )

        Button(
            onClick = {
                scope.launch {
                    working = true
                    failure = null
                    password = null
                    val result = withContext(Dispatchers.Default) {
                        SecretCodec.decrypt(code, master)
                    }
                    if (result is SecretCodec.DecryptResult.Success) {
                        if (onFill != null) {
                            onFill(result.password)
                        } else {
                            password = result.password
                            // For a password field in another app, for a short while.
                            DecryptedForFill.set(result.password, scannedLabel)
                        }
                    } else {
                        failure = result
                    }
                    working = false
                }
            },
            enabled = !working && code.isNotEmpty() && master.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (working) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(end = 12.dp),
                    strokeWidth = 2.dp
                )
                Text(stringResource(R.string.deriving_key))
            } else {
                Text(
                    stringResource(
                        if (onFill != null) R.string.autofill_decrypt_and_fill
                        else R.string.decrypt_button
                    )
                )
            }
        }

        failure?.let { result ->
            val message = when (result) {
                SecretCodec.DecryptResult.BadKeyOrCorrupt ->
                    stringResource(R.string.error_bad_key)

                is SecretCodec.DecryptResult.Malformed -> when (result.problem) {
                    SecretCodec.Problem.EMPTY_MASTER ->
                        stringResource(R.string.error_empty_master)

                    SecretCodec.Problem.TOO_SHORT ->
                        stringResource(R.string.error_too_short)

                    SecretCodec.Problem.INVALID_CHARACTER ->
                        stringResource(R.string.error_invalid_character, result.detail.orEmpty())

                    SecretCodec.Problem.UNSUPPORTED_VERSION ->
                        stringResource(R.string.error_unsupported_version, result.detail.orEmpty())
                }

                is SecretCodec.DecryptResult.Success -> null
            }

            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }

        password?.let {
            ResultCard(
                title = stringResource(R.string.password_result),
                value = it,
                monospace = false,
                hidden = true,
                plainCopy = true,
                footer = stringResource(
                    R.string.clipboard_cleared,
                    SecureClipboard.CLEAR_AFTER_SECONDS
                )
            )
            AutofillHint()
        }
    }
}
