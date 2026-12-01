package com.dulatheo.documentscanner.ui.licenses

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dulatheo.documentscanner.R
import com.dulatheo.documentscanner.ui.theme.LocalAppColors

/** One bundled component and where its license text lives (assets/licenses). */
private data class OpenSourceComponent(
    val name: String,
    val notice: String,
    val licenseName: String,
    val licenseAsset: String,
)

private const val APACHE = "licenses/apache-2.0.txt"

/**
 * Every third-party component shipped in the Android app, with the notice
 * its license asks to be reproduced. Keep in sync with app/build.gradle.kts
 * when adding dependencies.
 */
private val COMPONENTS = listOf(
    OpenSourceComponent("Tesseract OCR", "Copyright © Google Inc. and the Tesseract OCR contributors", "Apache License 2.0", APACHE),
    OpenSourceComponent("Tesseract4Android", "Copyright © 2019 Adaptech s.r.o., Robert Pösel", "Apache License 2.0", APACHE),
    OpenSourceComponent("Tesseract trained data (tessdata_fast)", "Copyright © Google Inc. and the Tesseract OCR contributors", "Apache License 2.0", APACHE),
    OpenSourceComponent("Leptonica", "Copyright © 2001-2020 Leptonica", "BSD 2-Clause License", "licenses/leptonica.txt"),
    OpenSourceComponent("libjpeg", "This software is based in part on the work of the Independent JPEG Group.", "IJG License", "licenses/libjpeg.txt"),
    OpenSourceComponent("libpng", "Copyright © 1995-2026 The PNG Reference Library Authors", "PNG Reference Library License v2", "licenses/libpng.txt"),
    OpenSourceComponent("PDFBox-Android", "Copyright © The Apache Software Foundation, Tom Roush. This product includes software developed at The Apache Software Foundation (https://www.apache.org/).", "Apache License 2.0", APACHE),
    OpenSourceComponent("Bouncy Castle", "Copyright © 2000-2024 The Legion of the Bouncy Castle Inc.", "MIT License", "licenses/bouncycastle.txt"),
    OpenSourceComponent("Android Jetpack (AndroidX, Jetpack Compose, Room, Navigation, Lifecycle)", "Copyright © The Android Open Source Project", "Apache License 2.0", APACHE),
    OpenSourceComponent("Accompanist", "Copyright © The Android Open Source Project", "Apache License 2.0", APACHE),
    OpenSourceComponent("Kotlin, kotlinx.coroutines", "Copyright © JetBrains s.r.o. and Kotlin Programming Language contributors", "Apache License 2.0", APACHE),
    OpenSourceComponent("Coil", "Copyright © Coil Contributors", "Apache License 2.0", APACHE),
    OpenSourceComponent("OkHttp, Okio", "Copyright © Square, Inc.", "Apache License 2.0", APACHE),
    OpenSourceComponent("Guava", "Copyright © The Guava Authors", "Apache License 2.0", APACHE),
    OpenSourceComponent("javax.inject", "Copyright © The JSR-330 Expert Group", "Apache License 2.0", APACHE),
    OpenSourceComponent("Google ML Kit, Google Play services, Google Play Billing Library", "Copyright © Google LLC", "Google APIs Terms of Service", "licenses/google-terms.txt"),
)

/** Open-source licenses for the components bundled in the app (opened from Home). */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val tokens = LocalAppColors.current
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.bg)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.licenses_back),
                    tint = tokens.ink,
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.licenses_title),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.ink,
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.licenses_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.ink2,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            items(COMPONENTS, key = { it.name }) { component ->
                ComponentCard(
                    component = component,
                    isExpanded = expanded == component.name,
                    onToggle = { expanded = if (expanded == component.name) null else component.name },
                )
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun ComponentCard(component: OpenSourceComponent, isExpanded: Boolean, onToggle: () -> Unit) {
    val tokens = LocalAppColors.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.surface)
            .border(1.dp, tokens.line, shape)
            .clickable(onClick = onToggle)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(component.name, style = MaterialTheme.typography.titleSmall, color = tokens.ink)
                Text(component.licenseName, style = MaterialTheme.typography.bodySmall, color = tokens.accent)
            }
            Icon(
                if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null,
                tint = tokens.ink3,
            )
        }
        Text(
            component.notice,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.ink2,
            modifier = Modifier.padding(top = 6.dp),
        )
        AnimatedVisibility(visible = isExpanded) {
            LicenseText(component.licenseAsset)
        }
    }
}

@Composable
private fun LicenseText(assetPath: String) {
    val tokens = LocalAppColors.current
    val context = LocalContext.current
    val text = remember(assetPath) {
        runCatching { context.assets.open(assetPath).bufferedReader().use { it.readText() } }
            .getOrDefault("")
            .trim()
    }
    SelectionContainer {
        Text(
            text,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = tokens.ink2,
            modifier = Modifier
                .padding(top = 10.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(tokens.bg)
                .padding(10.dp),
        )
    }
}
