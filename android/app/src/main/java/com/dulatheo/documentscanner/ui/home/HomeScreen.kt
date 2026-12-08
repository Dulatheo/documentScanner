package com.dulatheo.documentscanner.ui.home

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dulatheo.documentscanner.R
import com.dulatheo.documentscanner.data.model.DocumentWithDetails
import com.dulatheo.documentscanner.service.PremiumManager
import com.dulatheo.documentscanner.service.PremiumProducts
import com.dulatheo.documentscanner.ui.components.DocumentCard
import com.dulatheo.documentscanner.ui.components.ScanCornersIcon
import com.dulatheo.documentscanner.ui.components.ToastState
import com.dulatheo.documentscanner.ui.paywall.PaywallOutcome
import com.dulatheo.documentscanner.ui.paywall.PaywallScreen
import com.dulatheo.documentscanner.ui.theme.LocalAppColors
import java.text.SimpleDateFormat
import java.util.Locale

private val dateFormatter = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

/** Surfaces the free-tier saved-document cap (DESIGN_SPEC §5 "limited
 * document storage") before the user hits it, rather than only ever
 * explaining itself via the paywall shown when Save is actually blocked.
 * Only the "Premium for unlimited" portion (see [HomeScreen]) is styled
 * and tappable — this is the plain lead-in text before it, so it's empty
 * once premium (nothing left to show) or when there's nothing to attach
 * the link to yet (the empty-library case has no natural place for it). */
@Composable
private fun documentCountPrefix(count: Int, isPremium: Boolean): String {
    if (isPremium) {
        return if (count == 0) {
            stringResource(R.string.home_nothing_saved_yet)
        } else {
            pluralStringResource(R.plurals.home_document_count, count, count)
        }
    }
    return if (count == 0) {
        stringResource(R.string.home_empty_with_limit, PremiumManager.FREE_DOCUMENT_LIMIT)
    } else {
        stringResource(R.string.home_free_documents_progress, count, PremiumManager.FREE_DOCUMENT_LIMIT)
    }
}

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    /** Opens a saved document for viewing/editing (DESIGN_SPEC §4.4) — the
     * full [DocumentWithDetails] is already loaded here (this screen
     * observes it live), so the caller can seed
     * [com.dulatheo.documentscanner.ui.camera.ScanSessionViewModel.startExistingSession]
     * with it directly instead of a second fetch by id. */
    onOpenDocument: (DocumentWithDetails) -> Unit,
    onScan: () -> Unit,
    /** Opens the system photo picker; picked images start a new edit session. */
    onImportFromGallery: () -> Unit,
    /** Opens the open-source licenses screen (small button, bottom right). */
    onOpenLicenses: () -> Unit,
    premiumManager: PremiumManager,
    toast: ToastState,
) {
    val tokens = LocalAppColors.current
    val documents by viewModel.documents.collectAsState()
    val query by viewModel.searchQuery.collectAsState()
    val totalCount by viewModel.totalCount.collectAsState()
    var searchOpen by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    var showPaywall by remember { mutableStateOf(false) }
    var showSubscriptionInfo by remember { mutableStateOf(false) }
    // Observed (not just read) so Home recomposes when a purchase, restore
    // or refresh on resume changes entitlement.
    val isPremium by premiumManager.premiumState.collectAsState()
    // Long-pressing a card opens a small Rename/Delete menu rather than
    // jumping straight to a destructive confirmation.
    var actionMenuDocumentId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteDocument by remember { mutableStateOf<DocumentWithDetails?>(null) }
    var pendingRenameDocument by remember { mutableStateOf<DocumentWithDetails?>(null) }
    var renameInput by remember { mutableStateOf("") }
    val trialStartedToast = stringResource(R.string.toast_trial_started)
    val welcomePremiumToast = stringResource(R.string.toast_welcome_premium)
    val purchasesRestoredToast = stringResource(R.string.toast_purchases_restored)
    val noPurchaseFoundToast = stringResource(R.string.toast_no_purchase_found)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.bg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            PrivacyNote(modifier = Modifier.padding(top = 46.dp, start = 20.dp, end = 20.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, start = 20.dp, end = 20.dp, bottom = 4.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.home_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = tokens.ink,
                    )
                    val isPremiumNow = isPremium
                    val showPremiumLink = !isPremiumNow && totalCount > 0
                    Row(modifier = Modifier.padding(top = 5.dp)) {
                        Text(
                            text = documentCountPrefix(totalCount, isPremium),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.ink3,
                        )
                        if (showPremiumLink) {
                            Text(
                                text = stringResource(R.string.home_premium_for_unlimited),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = FontWeight.Medium,
                                    textDecoration = TextDecoration.Underline,
                                ),
                                color = tokens.accent,
                                modifier = Modifier.clickable { showPaywall = true },
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProBadge(
                        isPremium = isPremium,
                        onClick = {
                            if (isPremium) {
                                showSubscriptionInfo = true
                            } else {
                                showPaywall = true
                            }
                        },
                    )
                    if (totalCount > 0 || query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(tokens.surface)
                                .border(1.dp, tokens.line, CircleShape)
                                .clickable {
                                    searchOpen = !searchOpen
                                    // A closed search must not keep filtering the grid.
                                    if (!searchOpen) viewModel.onQueryChange("")
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.Search,
                                contentDescription = stringResource(R.string.home_search_documents),
                                tint = tokens.ink2,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }

            LaunchedEffect(searchOpen) {
                if (searchOpen) {
                    // Wait for AnimatedVisibility to attach the field.
                    kotlinx.coroutines.delay(50)
                    runCatching { searchFocus.requestFocus() }
                }
            }

            AnimatedVisibility(visible = searchOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(tokens.surface)
                        .border(1.dp, tokens.line, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    BasicTextField(
                        value = query,
                        onValueChange = viewModel::onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = tokens.ink, fontSize = 14.sp),
                        cursorBrush = Brush.verticalGradient(listOf(tokens.accent, tokens.accent)),
                        // Full width, so the whole field (not just the
                        // placeholder's width) takes the tap.
                        modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                        decorationBox = { inner ->
                            Box {
                                if (query.isEmpty()) {
                                    Text(stringResource(R.string.home_search_by_name), color = tokens.ink3, fontSize = 14.sp)
                                }
                                inner()
                            }
                        },
                    )
                }
            }

            if (totalCount == 0 && query.isEmpty()) {
                EmptyState(onScan = onScan, modifier = Modifier.weight(1f))
            } else if (documents.isEmpty() && query.isNotEmpty()) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Text(
                        stringResource(R.string.home_search_no_results, query),
                        color = tokens.ink2,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 150.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(18.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(documents, key = { it.document.id }) { doc: DocumentWithDetails ->
                        Box {
                            DocumentCard(
                                name = doc.document.name,
                                dateLabel = dateFormatter.format(java.util.Date(doc.document.createdAt)),
                                pageCount = doc.pages.size,
                                thumbnailPath = doc.orderedPages.firstOrNull()?.imagePath,
                                onClick = { onOpenDocument(doc) },
                                onLongClick = { actionMenuDocumentId = doc.document.id },
                                brightness = doc.orderedPages.firstOrNull()?.brightness ?: 0f,
                                contrast = doc.orderedPages.firstOrNull()?.contrast ?: 1f,
                            )
                            DropdownMenu(
                                expanded = actionMenuDocumentId == doc.document.id,
                                onDismissRequest = { actionMenuDocumentId = null },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.home_rename)) },
                                    onClick = {
                                        actionMenuDocumentId = null
                                        renameInput = doc.document.name
                                        pendingRenameDocument = doc
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_delete)) },
                                    onClick = {
                                        actionMenuDocumentId = null
                                        pendingDeleteDocument = doc
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom fade + floating scan button, always visible on Home.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(120.dp)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        1f to tokens.bg,
                    )
                )
        )
        // Gallery import, stacked above the scan button (DESIGN_SPEC §4.1) —
        // shown whether or not the library is empty, so a first document can
        // come from existing photos too.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 46.dp + 64.dp + 12.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(tokens.surface)
                .border(1.dp, tokens.line, CircleShape)
                .clickable(onClick = onImportFromGallery),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.PhotoLibrary,
                contentDescription = stringResource(R.string.home_import_from_gallery),
                tint = tokens.ink2,
                modifier = Modifier.size(18.dp),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 46.dp)
                .size(64.dp)
                .clip(CircleShape)
                .background(tokens.accent)
                .clickable(onClick = onScan),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.CameraAlt,
                contentDescription = stringResource(R.string.home_scan_a_document),
                tint = Color.White,
                modifier = Modifier.size(27.dp),
            )
        }
        // Small, low-key entry to the open-source licenses, bottom right and
        // vertically centred on the scan button.
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 24.dp, bottom = 46.dp + 16.dp)
                .size(32.dp)
                .clip(CircleShape)
                .clickable(onClick = onOpenLicenses),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = stringResource(R.string.licenses_title),
                tint = tokens.ink3,
                modifier = Modifier.size(18.dp),
            )
        }

        if (showPaywall) {
            PaywallScreen(premiumManager = premiumManager) { outcome ->
                showPaywall = false
                when (outcome) {
                    PaywallOutcome.TRIAL_STARTED -> toast.show(trialStartedToast)
                    PaywallOutcome.SUBSCRIBED -> toast.show(welcomePremiumToast)
                    PaywallOutcome.RESTORED -> toast.show(purchasesRestoredToast)
                    PaywallOutcome.NOT_RESTORED -> toast.show(noPurchaseFoundToast)
                    PaywallOutcome.DISMISSED -> {}
                }
            }
        }

        if (showSubscriptionInfo) {
            SubscriptionInfoDialog(
                premiumManager = premiumManager,
                onDismiss = { showSubscriptionInfo = false },
            )
        }

        pendingDeleteDocument?.let { doc ->
            AlertDialog(
                onDismissRequest = { pendingDeleteDocument = null },
                title = { Text(stringResource(R.string.home_delete_document_confirm_title, doc.document.name)) },
                text = {
                    Text(
                        stringResource(R.string.cant_be_undone),
                        color = tokens.ink2,
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.deleteDocument(doc)
                        pendingDeleteDocument = null
                    }) { Text(stringResource(R.string.action_delete)) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDeleteDocument = null }) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }

        pendingRenameDocument?.let { doc ->
            AlertDialog(
                onDismissRequest = { pendingRenameDocument = null },
                title = { Text(stringResource(R.string.home_rename_document_title)) },
                text = {
                    OutlinedTextField(
                        value = renameInput,
                        onValueChange = { renameInput = it },
                        label = { Text(stringResource(R.string.home_document_name_label)) },
                        singleLine = true,
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val trimmed = renameInput.trim()
                        if (trimmed.isNotEmpty()) {
                            viewModel.renameDocument(doc, trimmed)
                        }
                        pendingRenameDocument = null
                    }) { Text(stringResource(R.string.action_save)) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingRenameDocument = null }) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }
    }
}

/** Top-right entry point into Premium (DESIGN_SPEC §5) — always visible on
 * Home, unlike the inline "Premium for unlimited" subtitle link, which only
 * shows once the free-tier document limit is worth mentioning. A free user
 * taps it to open the paywall (same one that limit/tool gating opens);
 * once subscribed, it switches to a softer fill and tapping it opens
 * [SubscriptionInfoDialog] instead — confirming their status and handing
 * off to the platform's own subscription management, rather than the
 * paywall, which has no "already premium" state to show. */
@Composable
private fun ProBadge(isPremium: Boolean, onClick: () -> Unit) {
    val tokens = LocalAppColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (isPremium) tokens.accentSoft else tokens.accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Icon(
            Icons.Filled.WorkspacePremium,
            contentDescription = null,
            tint = if (isPremium) tokens.accent else Color.White,
            modifier = Modifier.size(14.dp),
        )
        Text(
            stringResource(R.string.pro_badge),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = if (isPremium) tokens.accent else Color.White,
        )
    }
}

/** Shown when a Premium user taps the PRO badge (see [ProBadge]'s doc
 * comment) — a free user gets the paywall instead, but there's nothing to
 * sell someone already subscribed, so this just confirms their status
 * (trial vs. plan, from [PremiumManager]'s Play Billing state —
 * DESIGN_SPEC §5) and hands off to Play Store's own subscription
 * management, which is where a real cancel/change-plan flow actually
 * lives. */
@Composable
private fun SubscriptionInfoDialog(premiumManager: PremiumManager, onDismiss: () -> Unit) {
    val tokens = LocalAppColors.current
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier.size(56.dp).clip(CircleShape).background(tokens.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.WorkspacePremium, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
            }
        },
        title = {
            Text(
                stringResource(R.string.subscription_pro_user_title),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        text = {
            val planId = premiumManager.activePlanId()
            Text(
                when {
                    premiumManager.isTrialActive() ->
                        stringResource(R.string.subscription_trial_days_left, premiumManager.trialDaysRemaining())
                    planId != null -> {
                        val plan = stringResource(
                            if (planId == PremiumProducts.BASE_PLAN_YEARLY) R.string.subscription_plan_yearly else R.string.subscription_plan_monthly
                        )
                        if (premiumManager.isAutoRenewing()) plan else stringResource(R.string.subscription_wont_renew, plan)
                    }
                    else -> stringResource(R.string.subscription_active)
                },
                color = tokens.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val packageName = context.packageName
                val intent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(
                        "https://play.google.com/store/account/subscriptions?sku=${PremiumProducts.SUBSCRIPTION_ID}&package=$packageName"
                    ),
                )
                context.startActivity(intent)
            }) { Text(stringResource(R.string.subscription_manage)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) }
        },
    )
}

@Composable
private fun EmptyState(onScan: () -> Unit, modifier: Modifier = Modifier) {
    val tokens = LocalAppColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(112.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(tokens.surface)
                .border(1.dp, tokens.line, RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center,
        ) {
            ScanCornersIcon(color = tokens.accent, size = 52.dp, strokeWidth = 2.4.dp)
        }
        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(R.string.home_empty_state_title),
            style = MaterialTheme.typography.titleMedium,
            color = tokens.ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.home_empty_state_body),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.ink2,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(250.dp),
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onScan,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = Color.White),
        ) {
            Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(9.dp))
            Text(stringResource(R.string.home_scan_a_document), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Small privacy reassurance pinned above the header (outside the scrolling
 * grid), so it stays visible however far the library is scrolled. Worded
 * as "not on our servers" rather than "never leaves the device": app data
 * is included in the user's own Google backup, and exports are shared. */
@Composable
private fun PrivacyNote(modifier: Modifier = Modifier) {
    val tokens = LocalAppColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.Lock,
            contentDescription = null,
            tint = tokens.ink3,
            modifier = Modifier.size(11.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = stringResource(R.string.home_privacy_note),
            color = tokens.ink3,
            fontSize = 11.sp,
            lineHeight = 14.sp,
        )
    }
}
