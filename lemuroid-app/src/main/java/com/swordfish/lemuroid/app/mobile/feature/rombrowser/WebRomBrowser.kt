// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import android.annotation.SuppressLint
import android.os.Build
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.swordfish.lemuroid.R

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WebRomBrowser(
    onClose: () -> Unit,
    onDownload: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val currentDownload by rememberUpdatedState(onDownload)
    var bookmarks by remember { mutableStateOf(RomCatalog.sources(context, "web_bookmarks")) }
    var address by remember { mutableStateOf(bookmarks.firstOrNull().orEmpty()) }
    var currentPage by remember { mutableStateOf("") }
    var showBookmarks by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val invalidLink = stringResource(R.string.rom_browser_web_invalid)
    val webView = remember(context) {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                settings.safeBrowsingEnabled = true
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    runCatching { RomCatalog.validUrl(request.url.toString()) }.isFailure

                override fun onPageFinished(view: WebView, url: String?) {
                    val valid = url?.let { runCatching { RomCatalog.validUrl(it) }.getOrNull() }
                    if (valid != null) {
                        currentPage = valid
                        address = valid
                    }
                }
            }
        }
    }

    fun navigate(url: String) {
        runCatching { RomCatalog.validUrl(url) }
            .onSuccess {
                address = it
                error = null
                webView.loadUrl(it)
            }
            .onFailure { error = invalidLink }
    }

    DisposableEffect(webView) {
        webView.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            val valid = runCatching { RomCatalog.validUrl(url) }.getOrNull()
            if (valid == null) {
                error = invalidLink
            } else {
                // Only pass the user-selected HTTPS link and suggested name.
                // No session cookies or credentials are extracted or transferred.
                val filename = URLUtil.guessFileName(valid, contentDisposition, mimeType)
                currentDownload(valid, filename)
            }
        }
        onDispose {
            webView.stopLoading()
            webView.setDownloadListener(null)
            webView.destroy()
        }
    }

    BackHandler {
        if (webView.canGoBack()) webView.goBack() else onClose()
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onClose) { Text(stringResource(R.string.rom_browser_close_web)) }
            TextButton(onClick = { if (webView.canGoBack()) webView.goBack() }) {
                Text(stringResource(R.string.rom_browser_web_back))
            }
            TextButton(onClick = { showBookmarks = true }) { Text(stringResource(R.string.rom_browser_bookmarks)) }
            DropdownMenu(expanded = showBookmarks, onDismissRequest = { showBookmarks = false }) {
                if (bookmarks.isEmpty()) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rom_browser_no_bookmarks)) }, onClick = { showBookmarks = false })
                }
                bookmarks.forEach { bookmark ->
                    DropdownMenuItem(
                        text = { Text(bookmark, maxLines = 2) },
                        onClick = {
                            showBookmarks = false
                            navigate(bookmark)
                        },
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(R.string.rom_browser_web_address)) },
            )
            Button(onClick = { navigate(address) }) { Text(stringResource(R.string.rom_browser_web_go)) }
        }
        Row {
            TextButton(
                enabled = currentPage.isNotBlank(),
                onClick = {
                    bookmarks = (bookmarks + currentPage).distinct()
                    RomCatalog.saveSources(context, bookmarks, "web_bookmarks")
                },
            ) { Text(stringResource(R.string.rom_browser_bookmark_add)) }
            TextButton(
                enabled = currentPage in bookmarks,
                onClick = {
                    bookmarks = bookmarks - currentPage
                    RomCatalog.saveSources(context, bookmarks, "web_bookmarks")
                },
            ) { Text(stringResource(R.string.rom_browser_bookmark_remove)) }
        }
        if (currentPage.isEmpty()) {
            Text(stringResource(R.string.rom_browser_web_hint), style = MaterialTheme.typography.bodySmall)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        AndroidView(factory = { webView }, modifier = Modifier.weight(1f).fillMaxWidth())
    }
}
