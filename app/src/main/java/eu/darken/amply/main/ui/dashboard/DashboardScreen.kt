package eu.darken.amply.main.ui.dashboard

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.twotone.Build
import androidx.compose.material.icons.twotone.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import eu.darken.amply.R
import eu.darken.amply.charging.core.BackendKind
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.ChargingState
import eu.darken.amply.charging.core.DeviceInfo
import eu.darken.amply.charging.core.SettingProbe
import eu.darken.amply.charging.core.PendingRequest
import eu.darken.amply.charging.core.SETTLING_WINDOW_MILLIS
import eu.darken.amply.charging.core.access.AccessSnapshot
import eu.darken.amply.charging.core.access.BackendStatus
import eu.darken.amply.charging.core.access.displayName
import eu.darken.amply.charging.core.access.shizuku.ManagerBackend
import eu.darken.amply.charging.core.access.withManagerName
import eu.darken.amply.charging.core.enforcement.EnforcementStatus
import eu.darken.amply.charging.core.isAwaitingReplug
import eu.darken.amply.charging.core.isSettling
import eu.darken.amply.charging.core.provesPolicyInEffect
import eu.darken.amply.charging.core.settlingTarget
import eu.darken.amply.common.ca.CaString
import eu.darken.amply.common.ca.caString
import eu.darken.amply.common.ca.toCaString
import eu.darken.amply.common.compose.AmplyCard
import eu.darken.amply.common.compose.AmplyCardActionLabel
import eu.darken.amply.common.compose.AmplyCardHeader
import eu.darken.amply.common.compose.AmplyCardToggleIndicator
import eu.darken.amply.common.compose.AmplyCardTone
import eu.darken.amply.common.compose.AmplyClickableCard
import eu.darken.amply.common.compose.AmplyPreview
import eu.darken.amply.common.compose.AmplyToggleCard
import eu.darken.amply.common.compose.PreviewWrapper
import eu.darken.amply.common.compose.asComposable
import eu.darken.amply.common.compose.description
import eu.darken.amply.common.compose.shortLabel
import eu.darken.amply.fullcharge.core.ChargeSessionRecord
import eu.darken.amply.fullcharge.core.InterruptionEvent
import eu.darken.amply.fullcharge.core.InterruptionOutcome
import eu.darken.amply.fullcharge.core.InterruptionReason
import eu.darken.amply.fullcharge.core.policyOrNull
import eu.darken.amply.battery.core.BatteryReadout
import eu.darken.amply.battery.ui.BatteryEffect
import eu.darken.amply.main.ui.setup.AccessSetupGuide
import eu.darken.amply.main.ui.setup.OemGuideCard
import eu.darken.amply.main.ui.setup.UnsupportedDeviceCard
import eu.darken.amply.rules.core.ChargeRule
import eu.darken.amply.rules.core.RuleCondition
import eu.darken.amply.rules.core.RulePhase
import eu.darken.amply.rules.core.RuleRuntimeState
import eu.darken.amply.rules.ui.displayTitle
import eu.darken.amply.stats.core.ChargeCurvePoint
import eu.darken.amply.stats.core.StatsLiveSession
import eu.darken.amply.upgrade.ui.brandTitle
import kotlinx.coroutines.delay

@Composable
fun DashboardScreen(
    state: DashboardUiState,
    adbCommand: String,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onStartFull: () -> Unit,
    onRestore: () -> Unit,
    onApply: (ChargePolicy) -> Unit,
    onQuickFullChargeChange: (Boolean) -> Unit,
    onAlarmEnabledChange: (Boolean) -> Unit,
    onAlarmTargetChange: (Int) -> Unit,
    onFixNotifications: () -> Unit,
    onOpenConditions: () -> Unit,
    onOpenBatteryHub: () -> Unit,
    onRetryCapture: () -> Unit,
    onStartVerification: () -> Unit,
    // Defaulted so the preview fixtures below stay as they are; the composition root passes the real
    // callback and the real availability flag.
    onProveLimit: () -> Unit = {},
    proveLimitAvailable: Boolean = false,
    onPinWidget: () -> Unit,
    onAddTile: () -> Unit,
    onDismissQuickAccess: () -> Unit,
    onDismissInterruption: () -> Unit,
    onNativeSettings: () -> Unit,
    onOpenShizuku: () -> Unit,
    onAllowShizuku: () -> Unit,
    onGrantWss: () -> Unit,
    onCopyAdb: () -> Unit,
    onCopyWebUsbLink: () -> Unit,
    onOpenContribution: () -> Unit,
    onEmailSupport: () -> Unit,
    onHelp: () -> Unit,
    // Unused while UpgradePromoCard is held back for launch (see its docs). Kept — together with the
    // root wiring in MainActivity — so re-adding the card is a one-line change here.
    onUpgrade: () -> Unit = {},
    // Injectable so a screenshot/preview fixture can render a live session at a believable age instead
    // of at "0m" — the screen is otherwise pure, and this is the one value it reads from the clock.
    nowElapsedRealtimeMillis: Long = SystemClock.elapsedRealtime(),
) {
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    // The tier word appears only once the entitlement says it is real: free — and
                    // "not answered yet", which is the state on every cold start — reads as the plain
                    // app name, so the title can never claim an upgrade that isn't there.
                    val isPro = state.upgrade?.isPro == true
                    Text(
                        brandTitle(includeQualifier = isPro, highlightQualifier = isPro),
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_refresh))
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.TwoTone.Settings, contentDescription = stringResource(R.string.action_settings))
                    }
                },
            )
        },
    ) { padding ->
        // Centre and cap the content width so cards don't stretch edge-to-edge on tablets.
        BoxWithConstraints(
            Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            val sidePadding = ((maxWidth - DASHBOARD_MAX_WIDTH) / 2).coerceAtLeast(16.dp)
            // Derived once and shared by the status + full-charge cards so they can never disagree
            // about whether the one-time charge is actually in effect.
            val sessionPresentation = SessionPresentation.from(state.session, state.charging.observation)
            // Only the charging card's session body adapts; its live reading and its slot do not. "On
            // the charger" is decided by the raw battery readout, never the recorder's DB row — see
            // ChargingCardPresentation for the truth rules.
            val chargingPresentation = ChargingCardPresentation.from(state.stats, state.batteryReadout)
            val unsupported = state.charging.observation is ChargeObservation.Unsupported
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = sidePadding, end = sidePadding, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Every card carries a stable key so a card appearing or disappearing above (the
                // interruption warning, the setup guide) can't renumber the rest and throw away their
                // remembered state — e.g. the alarm card's in-flight slider drag. Keys are unique per
                // render: the pairs that appear in both the supported and unsupported branches are
                // mutually exclusive.
                //
                // One construction site for the charging card, so the supported/unsupported branches
                // below can't drift apart. Its slot is fixed: it used to be promoted out of the tail
                // while plugged in, which meant the list visibly reshuffled under the user every time a
                // charger was connected. The card now carries a live reading in every state, so there is
                // nothing left to promote it for.
                val chargingItem: LazyListScope.() -> Unit = {
                    item(key = "dashboard.charging") {
                        ChargingCard(
                            presentation = chargingPresentation,
                            readout = state.batteryReadout,
                            onOpenHub = onOpenBatteryHub,
                            onRetryCapture = onRetryCapture,
                            nowElapsedRealtimeMillis = nowElapsedRealtimeMillis,
                            chargeTime = state.chargeTime,
                        )
                    }
                }

                item(key = "dashboard.hero") { StatusCard(state, sessionPresentation) }

                // Directly under the hero on BOTH branches: on a candidate or refuted device the
                // hero's "unsupported" line is exactly what this card has to explain, and on an
                // unconfirmed one it qualifies the policy the hero states.
                // CONFIRMED renders nothing, so it must not claim a list slot either — an empty item
                // would still cost the list's 12.dp inter-item spacing.
                state.charging.enforcement?.takeIf { it != EnforcementStatus.CONFIRMED }?.let { enforcement ->
                    item(key = "dashboard.enforcement") {
                        EnforcementCard(
                            status = enforcement,
                            onStartVerification = onStartVerification,
                            onProveLimit = onProveLimit,
                            proveLimitAvailable = proveLimitAvailable,
                            candidateMapping = state.charging.candidateMapping,
                        )
                    }
                }

                if (unsupported) {
                    // No interruption card or setup guide exists on this branch, so the charging card
                    // follows the hero directly.
                    chargingItem()
                    // Unsupported devices cannot use the Pixel policy/charge controls; showing them
                    // greyed-out (and a "Pixel settings" action) only confuses non-Pixel users. Offer
                    // a contribution path instead, and keep only the restore card if a session lingers.
                    // The same holds for a CANDIDATE build, where the controls *would* work once the
                    // user opts in: leaving them out is deliberate, not an oversight. The enforcement
                    // card is the call to action, and a disabled-but-visible row of percentages beside
                    // it reads as a broken control rather than an offer.
                    if (state.session != null) {
                        item(key = "dashboard.fullcharge") {
                            FullChargeCard(
                                presentation = sessionPresentation,
                                canControl = state.charging.controlEnabled &&
                                    state.charging.access?.canControl == true,
                                onStart = onStartFull,
                                onRestore = onRestore,
                            )
                        }
                    }
                    // If the reconnect gesture is still switched on (e.g. the device became unsupported
                    // after it was enabled), keep the card so the user can turn it — and its foreground
                    // service — off. The card renders as disable-only when control isn't available.
                    if (state.quickFullChargeEnabled) {
                        item(key = "dashboard.reconnect") {
                            QuickFullChargeCard(
                                enabled = true,
                                anyLevel = state.quickFullChargeAnyLevel,
                                canControl = state.charging.controlEnabled &&
                                    state.charging.access?.canControl == true,
                                onEnabledChange = onQuickFullChargeChange,
                            )
                        }
                    }
                    // Point unsupported devices at their OEM's own charge-protection setting.
                    item(key = "dashboard.oemguide") {
                        OemGuideCard(
                            manufacturer = state.charging.device.manufacturer
                                .ifBlank { stringResource(R.string.dashboard_manufacturer_fallback) },
                            onOpenSettings = onNativeSettings,
                            isLineageOs = state.charging.device.isLineageOs,
                        )
                    }
                } else {
                    // Interrupted-session warning sits right under the hero, but only on a device
                    // whose support is positively resolved (a live adapter is selected). Silent
                    // otherwise — a warning about a restore Amply cannot even perform would confuse.
                    val interruption = state.interruption
                    if (interruption != null && state.charging.controlEnabled) {
                        item(key = "dashboard.interruption") { InterruptionCard(interruption, onDismissInterruption) }
                    }
                    // Shizuku-only adapters (OnePlus/ColorOS) can't use WSS at all, so the WSS/ADB
                    // setup guide would ask for an ineffective grant — the dedicated
                    // "Shizuku required" banner below covers their setup instead.
                    if (!state.charging.writeRequiresShizuku && state.charging.access?.direct?.ready != true) {
                        item(key = "dashboard.setupguide") {
                            AccessSetupGuide(
                                state = state,
                                adbCommand = adbCommand,
                                onOpenShizuku = onOpenShizuku,
                                onAllowShizuku = onAllowShizuku,
                                onGrantWss = onGrantWss,
                                onCopyAdb = onCopyAdb,
                                onCopyWebUsbLink = onCopyWebUsbLink,
                            )
                        }
                    }

                    // Below the interruption warning and the setup guide above, so a restore that is
                    // still owed and an unfinished setup keep the top of the list.
                    chargingItem()

                    item(key = "dashboard.fullcharge") {
                        FullChargeCard(
                            presentation = sessionPresentation,
                            canControl = state.charging.canApply,
                            onStart = onStartFull,
                            onRestore = onRestore,
                        )
                    }
                    item(key = "dashboard.policy") { PolicyCard(state, onApply, onNativeSettings) }
                    // Right below the policy it conditionally overrides, and above the reconnect
                    // gesture — the two read as one group of "things that change the policy for you".
                    // Waits for the adapter: candidateMapping reads false until then, which would
                    // briefly offer the editor on a build where rules never run.
                    if (state.charging.adapterResolved) {
                        item(key = "dashboard.conditions") {
                            ConditionsCard(
                                state = state.conditions,
                                showProBadge = shouldShowUpgradePromo(state.upgrade),
                                onOpen = onOpenConditions,
                                unavailable = state.charging.candidateMapping,
                            )
                        }
                    }
                    // Hidden where the adapter has no reachable arming basis at all — unless it is
                    // still switched on and needs a way to be turned off.
                    if (state.charging.reconnectSupported || state.quickFullChargeEnabled) {
                        item(key = "dashboard.reconnect") {
                            QuickFullChargeCard(
                                enabled = state.quickFullChargeEnabled,
                                // The *effective* basis, not the stored sub-option: where the
                                // limit-hold basis cannot arm, the gesture runs any-level whatever
                                // the setting says, and the body copy has to describe that.
                                anyLevel = state.quickFullChargeAnyLevel ||
                                    state.charging.reconnectAnyLevelOnly,
                                canControl = state.charging.reconnectSupported && state.charging.canApply,
                                onEnabledChange = onQuickFullChargeChange,
                            )
                        }
                    }
                }

                // Shared tail: the alarm renders on every device class.
                item(key = "dashboard.alarm") {
                    ChargeAlarmCard(
                        config = state.alarm,
                        notificationsBlocked = state.notificationsBlocked,
                        onEnabledChange = onAlarmEnabledChange,
                        onTargetChange = onAlarmTargetChange,
                        onFixNotifications = onFixNotifications,
                    )
                }

                if (unsupported) {
                    if (state.charging.contributionWanted) {
                        item(key = "dashboard.unsupported") {
                            UnsupportedDeviceCard(
                                // On a custom ROM the unmapped thing is the ROM, not the vendor —
                                // a LineageOS Pixel is not "not mapped for Google devices".
                                platformLabel = if (state.charging.device.isLineageOs) {
                                    stringResource(R.string.platform_name_lineageos)
                                } else {
                                    state.charging.device.manufacturer
                                        .ifBlank { stringResource(R.string.dashboard_manufacturer_fallback) }
                                },
                                showGuidedWizard = state.charging.guidedCaptureUseful,
                                candidateMapping = state.charging.candidateMapping,
                                shizuku = state.charging.access?.shizuku,
                                onOpenWizard = onOpenContribution,
                                onAllowShizuku = onAllowShizuku,
                                onOpenShizuku = onOpenShizuku,
                                onEmail = onEmailSupport,
                                onHelp = onHelp,
                            )
                        }
                    }
                } else {
                    // Promote the widget/tile shortcuts only once setup is done (the setup guide above
                    // has disappeared) and while at least one shortcut is still undiscovered.
                    if (shouldShowQuickAccess(
                            // Promote the shortcuts only once they'd actually work — for Shizuku-only
                            // adapters WSS alone isn't enough, so gate on canApply, not just WSS.
                            canApply = state.charging.canApply,
                            presenceChecked = state.quickAccessChecked,
                            quickAccess = state.quickAccess,
                        )
                    ) {
                        item(key = "dashboard.quickaccess") {
                            QuickAccessCard(
                                widgetAdded = state.quickAccess.widgetAdded,
                                tileAdded = state.quickAccess.tileAdded,
                                tileRequestPending = state.tileRequestPending,
                                // Settled and not upgraded only: an unsettled entitlement badges
                                // nothing.
                                showProBadge = shouldShowUpgradePromo(state.upgrade),
                                onPinWidget = onPinWidget,
                                onAddTile = onAddTile,
                                onDismiss = onDismissQuickAccess,
                            )
                        }
                    }
                    val access = state.charging.access
                    when {
                        // System-namespace adapters (OnePlus/ColorOS): writes need Shizuku even
                        // when WSS is granted, so nudge toward it and the controls above are
                        // disabled until it is connected.
                        state.charging.controlEnabled &&
                            state.charging.writeRequiresShizuku &&
                            access?.shizuku?.ready != true -> item(key = "dashboard.shizukubanner") {
                            ShizukuBanner(
                                running = access?.shizuku?.available == true,
                                manager = access?.shizuku?.manager,
                                requiredForControl = true,
                                onOpen = onOpenShizuku,
                                onAllow = onAllowShizuku,
                            )
                        }
                        // Only nudge toward Shizuku once the user is already on the WSS-only
                        // (computer) path: durable control is present but Shizuku isn't, so exact
                        // readback/diagnostics are missing. Sync-readback adapters verify through
                        // any backend, so the readback pitch would be wrong there.
                        access?.direct?.ready == true && !access.canVerify && !state.charging.syncVerification -> item(key = "dashboard.shizukubanner") {
                            ShizukuBanner(
                                running = access.shizuku.available,
                                manager = access.shizuku.manager,
                                requiredForControl = false,
                                onOpen = onOpenShizuku,
                                onAllow = onAllowShizuku,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val DASHBOARD_MAX_WIDTH = 600.dp

/** The hero is no longer identifiable by a clickable battery line, so tests anchor on this instead. */
const val HERO_CARD_TEST_TAG = "dashboard.hero.card"

@Composable
private fun StatusCard(
    state: DashboardUiState,
    presentation: SessionPresentation,
) {
    val observation = state.charging.observation
    val pending = state.charging.pending

    // Drive a live clock so the "applying…" cue and its spinner clear promptly at the end of the window.
    // The repository refresh at the deadline is owned by DashboardViewModel so it survives navigation
    // away from the dashboard (opening the battery hub); this clock is presentation-only.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(pending) {
        // Awaiting-replug requests have no countdown to animate; the clock only serves isSettling.
        if (pending != null && !pending.awaitingReplug) {
            val end = pending.requestedAt + SETTLING_WINDOW_MILLIS
            while (System.currentTimeMillis() < end) {
                now = System.currentTimeMillis()
                delay(500)
            }
            now = System.currentTimeMillis()
        }
    }
    val settling = state.charging.isSettling(now)
    val enforcementUnverified = state.charging.enforcement == EnforcementStatus.UNVERIFIED
    // The two tiers that keep control off publish ChargeObservation.Unsupported, and its generic
    // "Unsupported device" wording contradicts the enforcement card directly below: the adapter did
    // match, and on a candidate build the controls are one tap away. Presentation only — the tier is
    // read here, never decided here.
    val gatedTier = state.charging.enforcement
        ?.takeIf { observation is ChargeObservation.Unsupported }
        ?.takeIf { it == EnforcementStatus.CANDIDATE || it == EnforcementStatus.REFUTED }
    // Three independent reasons to withhold the green check, all about the same gap between "the ROM
    // stored the policy" and "the charger is acting on it". Any one alone is disqualifying:
    //  - the policy itself may be conditional — a readback of adaptive proves the mode is set, not
    //    that it is doing anything right now;
    //  - the build's enforcement may never have been confirmed, and on these adapters no readback can
    //    confirm it (see EnforcementVerdictEngine — observation can only ever refute);
    //  - the ROM may have sampled the policy when this plug session started, so a stored cap the
    //    hardware has not confirmed is not yet a cap.
    val policyInEffect = observation.provesPolicyInEffect() &&
        !enforcementUnverified &&
        !state.charging.capAwaitsHardwareConfirmation

    // Not clickable. The card states the policy; the measurements (and the way through to them) live
    // in the charging card below. A whole-card tap here used to land on voltage and cycle counts,
    // which is not what "Limited to 80%" promises.
    AmplyCard(tone = AmplyCardTone.SurfaceContainer, modifier = Modifier.testTag(HERO_CARD_TEST_TAG)) {
        // Custom header: state-dependent leading spinner/icon, hero titleLarge, and dynamic tint —
        // not expressible via the standard AmplyCardHeader, so laid out inline.
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (settling) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            } else {
                Icon(
                    imageVector = if (policyInEffect) Icons.Default.CheckCircle else Icons.Default.Security,
                    contentDescription = null,
                    tint = if (policyInEffect) Color(0xFF1A7F5A) else MaterialTheme.colorScheme.tertiary,
                )
            }
            Text(
                when {
                    settling -> stringResource(R.string.dashboard_applying)
                    presentation == SessionPresentation.ACTIVE ->
                        stringResource(R.string.dashboard_session_once_title)
                    else -> observation.title(gatedTier).asComposable()
                },
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
        }
        if (!settling) {
            // One explanatory line: during a one-time charge, which policy comes back; otherwise
            // what the current policy does. Phrased as definitions so it stays honest when the
            // observation is only "last requested". Sits directly under the title; the
            // provenance line below is closer to metadata.
            val explanation = if (presentation == SessionPresentation.ACTIVE) {
                state.session?.let {
                    stringResource(R.string.dashboard_session_returns, it.restorePolicy.shortLabel().asComposable())
                }
            } else if (gatedTier == EnforcementStatus.CANDIDATE) {
                // There is no policy to describe yet, so this slot points at the enforcement card instead.
                // REFUTED gets no line here: its title already carries the sense, and the provenance
                // line below states the refutation — repeating the card's paragraph would be noise.
                stringResource(
                    if (state.charging.candidateMapping) {
                        R.string.dashboard_enforcement_candidate_mapping_hero_body
                    } else {
                        R.string.dashboard_enforcement_candidate_hero_body
                    },
                )
            } else {
                observation.policyOrNull()?.description()?.asComposable()
            }
            explanation?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // What the battery is observably doing — the payoff line for the policy above. Read off the
        // public broadcast alone rather than from the policy, because the title is often only a
        // last-requested claim; restating it here would look like corroboration. Has its own top
        // spacing because the explanation line above is absent while settling or on unsupported
        // devices. The raw numbers live in the charging card below, not here.
        Spacer(Modifier.height(8.dp))
        Text(
            batteryEffectLine(BatteryEffect.from(state.batteryReadout)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Divider marks the boundary between "what the current policy is" (title + explanation +
        // live battery reading) above and the provenance metadata below — where the reading comes
        // from and which device.
        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        Text(
            observation.detail(state.charging.access?.shizuku?.manager).asComposable(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // The provenance line above says where the value was read; on an unconfirmed build it must
        // not be left to imply the hardware agreed.
        if (enforcementUnverified) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dashboard_enforcement_unverified_note),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        // Same gap as the note above, different cause: the value is stored and the hardware has not
        // said it is acting on it. Neutral rather than an error colour — nothing is wrong here, the
        // limit simply is not shown to be doing anything yet.
        if (state.charging.capAwaitsHardwareConfirmation) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dashboard_cap_unconfirmed_note),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Standing adapter fact (write latency, Shizuku requirement, replug semantics) — only set
        // while control is enabled, so it never repeats a gate-failure reason shown above. Hidden
        // while a replug is pending: the transient hint below states the same fact as an instruction,
        // and printing both would say "reconnect the charger" twice on latched adapters. Hidden while
        // a cap is unconfirmed for the reverse reason: this line explains when a change is picked up,
        // which under the note above would read as the effect the note just withheld.
        state.charging.adapterDetail
            ?.takeIf { !state.charging.isAwaitingReplug() && !state.charging.capAwaitsHardwareConfirmation }
            ?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    it.asComposable(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        // Provenance, not a second policy claim: the title above already says what the policy is,
        // this says who chose it. Withheld while a session or a settling write owns the display —
        // those are the current authors, and naming a rule there would be wrong.
        if (!settling && presentation != SessionPresentation.ACTIVE) {
            state.conditions.activeRule?.let { rule ->
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.dashboard_hero_condition, rule.displayTitle()),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(
                R.string.dashboard_device_line,
                state.charging.device.model,
                state.charging.device.sdk,
            ),
            style = MaterialTheme.typography.labelMedium,
        )
        if (settling) {
            val target = state.charging.settlingTarget()?.shortLabel()?.asComposable()
                ?: stringResource(R.string.dashboard_settling_fallback_target)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dashboard_waiting_target, target),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
        } else if (state.charging.isAwaitingReplug()) {
            // Plug-latched adapters: the configured value is real (the title/readback above is
            // honest) but the charging hardware only samples it at the next plug session. No
            // spinner — there is no clock running down, only a condition the user completes.
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dashboard_waiting_replug),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
        } else if (state.charging.unconfirmedTarget != null) {
            // The hardware was expected to confirm this policy and hasn't, well past the settling
            // window — the configured setting may not actually be applying. Beats the apply
            // message, which narrates exactly the request this contradicts.
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
                Text(
                    stringResource(
                        R.string.dashboard_hw_unconfirmed,
                        state.charging.unconfirmedTarget.shortLabel().asComposable(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        } else {
            // The repository's apply message describes the request the settling line already
            // narrates, so only show it once settling has resolved.
            state.charging.message?.let {
                Text(
                    it.asComposable(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** Renders a [BatteryEffect] — the mapping decides *what* is true, this only says it in words. */
@Composable
private fun batteryEffectLine(effect: BatteryEffect): String {
    if (effect is BatteryEffect.Unknown) return stringResource(R.string.dashboard_effect_unknown)
    val level = effect.percent?.let { "$it%" } ?: stringResource(R.string.battery_value_not_reported)
    return stringResource(
        when (effect) {
            is BatteryEffect.Charging -> R.string.dashboard_effect_charging
            is BatteryEffect.ConnectedNotCharging -> R.string.dashboard_effect_connected_not_charging
            is BatteryEffect.Connected -> R.string.dashboard_effect_connected
            is BatteryEffect.Full -> R.string.dashboard_effect_full
            is BatteryEffect.OnBattery -> R.string.dashboard_effect_on_battery
            BatteryEffect.Unknown -> error("handled above")
        },
        level,
    )
}

@Composable
private fun FullChargeCard(
    presentation: SessionPresentation,
    canControl: Boolean,
    onStart: () -> Unit,
    onRestore: () -> Unit,
) {
    // Any session record offers the restore action; only an observed full-charge policy (verified
    // or last requested) claims the one-time charge is running.
    val active = presentation != SessionPresentation.NONE
    AmplyCard(tone = AmplyCardTone.PrimaryContainer) {
        Text(
            when (presentation) {
                SessionPresentation.NONE -> stringResource(R.string.dashboard_fullcharge_idle_title)
                SessionPresentation.ACTIVE -> stringResource(R.string.dashboard_fullcharge_active_title)
                SessionPresentation.RECORDED -> stringResource(R.string.dashboard_fullcharge_recorded_title)
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        when (presentation) {
            // The status card explains an ACTIVE session; repeating it here would duplicate.
            SessionPresentation.ACTIVE -> Unit
            SessionPresentation.NONE -> Text(
                stringResource(R.string.dashboard_fullcharge_idle_body),
                style = MaterialTheme.typography.bodyMedium,
            )
            SessionPresentation.RECORDED -> Text(
                stringResource(R.string.dashboard_fullcharge_recorded_body),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = if (active) onRestore else onStart,
            // Restore also writes, so it needs a working backend too — gating only on `active`
            // would keep it enabled after Shizuku drops mid-session on a Shizuku-only adapter,
            // where tapping it just fails. The Shizuku-required banner guides reconnection.
            enabled = canControl,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                if (active) Icons.Default.PowerSettingsNew else Icons.Default.BatteryChargingFull,
                contentDescription = null,
            )
            Text(
                if (active) {
                    stringResource(R.string.dashboard_fullcharge_restore)
                } else {
                    stringResource(R.string.dashboard_fullcharge_start)
                },
                Modifier.padding(start = 8.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PolicyCard(
    state: DashboardUiState,
    onApply: (ChargePolicy) -> Unit,
    onNativeSettings: () -> Unit,
) {
    val choices = state.charging.supportedPolicies
        .ifEmpty {
            // Adapter not resolved yet (detecting/preview default): show the classic layout instead
            // of an empty card.
            listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Adaptive, ChargePolicy.Unrestricted)
        }
        .map { it to it.choiceLabel() }
    val selectedPolicy = selectedPolicyFor(state.session, state.charging.observation)
    AmplyCard {
        AmplyCardHeader(
            title = stringResource(R.string.dashboard_policy_card_title),
            trailing = {
                TextButton(
                    onClick = onNativeSettings,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        stringResource(R.string.dashboard_native_settings),
                        Modifier.padding(start = 4.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            },
        )
        Spacer(Modifier.height(8.dp))
        val choiceEnabled = state.charging.canApply && !state.charging.busy
        if (choices.size <= 4) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                choices.forEachIndexed { index, (policy, label) ->
                    SegmentedButton(
                        selected = selectedPolicy == policy,
                        onClick = { onApply(policy) },
                        enabled = choiceEnabled,
                        shape = SegmentedButtonDefaults.itemShape(index, choices.size),
                    ) {
                        Text(label)
                    }
                }
            }
        } else {
            // More options than a segmented row can fit legibly (Samsung: four limits + two modes).
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.forEach { (policy, label) ->
                    FilterChip(
                        selected = selectedPolicy == policy,
                        onClick = { onApply(policy) },
                        enabled = choiceEnabled,
                        label = { Text(label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickFullChargeCard(
    enabled: Boolean,
    anyLevel: Boolean,
    canControl: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    // When the gesture can neither be used nor turned off, dim the whole card so it reads as
    // disabled like the other controls, instead of showing a full-colour but inert toggle.
    val interactive = enabled || canControl
    AmplyToggleCard(
        checked = enabled,
        onCheckedChange = onEnabledChange,
        enabled = interactive,
        contentAlpha = if (interactive) 1f else 0.38f,
    ) {
        AmplyCardHeader(
            title = stringResource(R.string.dashboard_reconnect_title),
            icon = Icons.Default.Bolt,
            trailing = { AmplyCardToggleIndicator(checked = enabled, enabled = interactive) },
        )
        Text(
            when {
                enabled && anyLevel -> stringResource(R.string.dashboard_reconnect_body_on_any_level)
                enabled -> stringResource(R.string.dashboard_reconnect_body_on)
                // The off-state has to describe the basis this device would actually use. Naming
                // the hold where it can never happen was wrong twice over on a legacy Samsung: it
                // promised a hold the ROM does not report, and named 80% next to that device's
                // real 85% limit shown one card above.
                anyLevel -> stringResource(R.string.dashboard_reconnect_body_off_any_level)
                else -> stringResource(R.string.dashboard_reconnect_body_off)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@AmplyPreview
@Composable
private fun QuickFullChargeCardPreview() = PreviewWrapper {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        QuickFullChargeCard(
            enabled = true,
            anyLevel = false,
            canControl = true,
            onEnabledChange = {},
        )
        QuickFullChargeCard(
            enabled = true,
            anyLevel = true,
            canControl = true,
            onEnabledChange = {},
        )
    }
}

// The title row carries the switch alone now; make sure it degrades gracefully at large font scales.
@Preview(name = "Large font", showBackground = true, fontScale = 1.5f)
@Composable
private fun QuickFullChargeCardLargeFontPreview() = PreviewWrapper {
    QuickFullChargeCard(
        enabled = true,
        anyLevel = true,
        canControl = true,
        onEnabledChange = {},
    )
}

/**
 * The setup nudge for the privileged manager, in its two flavors: required for control, or merely
 * better. Like the upgrade promo, the whole card is the tap target — it carries exactly one action,
 * and the action changes with [running] (allow Amply in a manager that is up, or open/install one
 * that isn't), so the card's click label follows it. [manager] names the detected manager; null
 * reads as "Shizuku or Porter".
 */
@Composable
private fun ShizukuBanner(
    running: Boolean,
    manager: ManagerBackend?,
    requiredForControl: Boolean,
    onOpen: () -> Unit,
    onAllow: () -> Unit,
) {
    val managerName = manager.displayName().asComposable()
    val actionLabel = if (running) {
        stringResource(R.string.dashboard_shizuku_allow)
    } else {
        stringResource(R.string.dashboard_shizuku_open, managerName)
    }
    AmplyClickableCard(
        onClick = if (running) onAllow else onOpen,
        onClickLabel = actionLabel,
        tone = AmplyCardTone.TertiaryContainer,
    ) {
        AmplyCardHeader(
            title = stringResource(
                if (requiredForControl) R.string.dashboard_shizuku_required_title
                else R.string.dashboard_shizuku_title,
                managerName,
            ),
            // A wrench, matching the access setup guide: this card is setup work, not a status.
            icon = Icons.TwoTone.Build,
            iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
            titleStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        )
        Text(
            stringResource(
                if (requiredForControl) R.string.dashboard_shizuku_required_body
                else R.string.dashboard_shizuku_body,
                managerName,
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(8.dp))
        AmplyCardActionLabel(
            text = actionLabel,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.align(Alignment.End),
        )
    }
}

// Both variants, and both action states: the card's one tap target changes what it does with the
// label, so they have to be seen together. One fixture per manager naming: none detected, Porter,
// Shizuku.
@AmplyPreview
@Composable
private fun ShizukuBannerPreview() = PreviewWrapper {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ShizukuBanner(running = false, manager = null, requiredForControl = true, onOpen = {}, onAllow = {})
        ShizukuBanner(
            running = false,
            manager = ManagerBackend.PORTER,
            requiredForControl = false,
            onOpen = {},
            onAllow = {},
        )
        ShizukuBanner(
            running = true,
            manager = ManagerBackend.SHIZUKU,
            requiredForControl = false,
            onOpen = {},
            onAllow = {},
        )
    }
}

@Composable
private fun InterruptionCard(
    event: InterruptionEvent,
    onDismiss: () -> Unit,
) {
    // Tertiary-container "attention" tone, matching the ShizukuBanner. Copy is deliberately neutral —
    // the reason never asserts a force-stop, only that Amply was stopped/interrupted.
    AmplyCard(tone = AmplyCardTone.TertiaryContainer) {
        Text(
            stringResource(
                when (event.outcome) {
                    InterruptionOutcome.RESTORED_LATE -> R.string.dashboard_interruption_title_restored
                    InterruptionOutcome.STILL_PENDING -> R.string.dashboard_interruption_title_pending
                    InterruptionOutcome.UNCONFIRMED -> R.string.dashboard_interruption_title_unconfirmed
                },
            ),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        val reason = stringResource(
            when (event.reason) {
                InterruptionReason.USER_STOPPED -> R.string.dashboard_interruption_reason_user
                InterruptionReason.OTHER -> R.string.dashboard_interruption_reason_other
            },
        )
        val outcome = stringResource(
            when (event.outcome) {
                InterruptionOutcome.RESTORED_LATE -> R.string.dashboard_interruption_outcome_restored
                InterruptionOutcome.STILL_PENDING -> R.string.dashboard_interruption_outcome_pending
                InterruptionOutcome.UNCONFIRMED -> R.string.dashboard_interruption_outcome_unconfirmed
            },
        )
        Text("$reason $outcome", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.dashboard_interruption_dismiss_action))
        }
    }
}

/**
 * [gatedTier] is the enforcement tier *when it is the reason control is off* (see StatusCard) — the
 * device is matched and mapped, so the tier speaks for itself instead of the generic unsupported copy.
 */
private fun ChargeObservation.title(gatedTier: EnforcementStatus?): CaString = when (gatedTier) {
    EnforcementStatus.CANDIDATE -> R.string.dashboard_enforcement_candidate_hero_title.toCaString()
    EnforcementStatus.REFUTED -> R.string.dashboard_enforcement_refuted_hero_title.toCaString()
    else -> untieredTitle()
}

private fun ChargeObservation.untieredTitle(): CaString = when (this) {
    is ChargeObservation.Verified -> if (backend == BackendKind.BATTERY_HARDWARE) {
        caString { it.getString(R.string.dashboard_status_verified_active, policy.shortLabel().get(it)) }
    } else {
        policy.shortLabel()
    }
    is ChargeObservation.LastRequested -> policy.shortLabel()
    is ChargeObservation.NeedsSetup -> R.string.dashboard_status_setup_required.toCaString()
    is ChargeObservation.Unsupported -> R.string.dashboard_status_unsupported.toCaString()
    is ChargeObservation.Unknown -> R.string.dashboard_status_unknown.toCaString()
}

private fun ChargeObservation.detail(manager: ManagerBackend?): CaString = when (this) {
    // The backend placeholder stays in both readback strings: this line's job is provenance.
    is ChargeObservation.Verified -> when {
        backend == BackendKind.BATTERY_HARDWARE -> R.string.dashboard_detail_hw_confirmed.toCaString()
        systemManaged -> R.string.dashboard_detail_system_managed.toCaString()
        policy.enforcementIsConditional -> caString {
            it.getString(R.string.dashboard_detail_readback_conditional, backend.readbackSource(manager).get(it))
        }
        else -> caString {
            it.getString(R.string.dashboard_detail_readback, backend.readbackSource(manager).get(it))
        }
    }
    is ChargeObservation.LastRequested -> R.string.dashboard_detail_last_requested.withManagerName(manager)
    is ChargeObservation.NeedsSetup -> reason
    is ChargeObservation.Unsupported -> reason
    is ChargeObservation.Unknown -> reason
}

private fun BackendKind.readbackSource(manager: ManagerBackend?): CaString = if (this == BackendKind.SHIZUKU) {
    manager.displayName()
} else {
    name.replace('_', ' ').lowercase().toCaString()
}

@Composable
private fun ChargePolicy.choiceLabel(): String = when (this) {
    is ChargePolicy.FixedLimit -> stringResource(R.string.dashboard_policy_choice_fixed, percent)
    ChargePolicy.Adaptive -> stringResource(R.string.dashboard_policy_choice_adaptive)
    ChargePolicy.Unrestricted -> stringResource(R.string.dashboard_policy_choice_100)
    ChargePolicy.PauseAtFull -> stringResource(R.string.dashboard_policy_choice_pause)
}

@AmplyPreview
@Composable
private fun DashboardScreenPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            quickFullChargeEnabled = true,
            // Presence check done, nothing discovered yet — renders the quick-access promotion.
            quickAccessChecked = true,
            // Settled and not upgraded: the plain app-name title, plus the quick-access Pro badge.
            upgrade = UpgradeSnapshot(isPro = false, isSettled = true),
            // A resolved interruption: the warning card sits under the hero until dismissed.
            interruption = InterruptionEvent(
                occurredAtMillis = 0L,
                reason = InterruptionReason.USER_STOPPED,
                outcome = InterruptionOutcome.RESTORED_LATE,
                workId = "preview",
            ),
            // A condition currently holding the 80% limit — renders both the conditions card and the
            // hero's provenance line, which agree with the verified policy below.
            conditions = ConditionsState(
                rules = listOf(
                    ChargeRule(
                        id = "desk",
                        label = "Desk",
                        condition = RuleCondition.BluetoothDevice("AA:BB:CC:DD:EE:FF", "Desk speaker"),
                        policyId = ChargePolicy.FixedLimit(80).stableId,
                    ),
                ),
                runtime = RuleRuntimeState(
                    phase = RulePhase.ACTIVE,
                    activeRuleId = "desk",
                    targetPolicyId = ChargePolicy.FixedLimit(80).stableId,
                    baselinePolicyId = ChargePolicy.Adaptive.stableId,
                ),
            ),
            // Held at the 80% limit: paired with the policy so the reading reads as the effect.
            batteryReadout = BatteryReadout(
                levelPercent = 80,
                status = android.os.BatteryManager.BATTERY_STATUS_NOT_CHARGING,
                temperatureTenthsC = 298,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 8", 36, "preview"),
                adapterName = "Pixel Charge Control".toCaString(),
                adapterId = "pixel",
                adapterDetail = "Charging changes take about 15 seconds to reach the hardware".toCaString(),
                supportedPolicies = listOf(
                    ChargePolicy.FixedLimit(80),
                    ChargePolicy.Adaptive,
                    ChargePolicy.Unrestricted,
                ),
                reconnectSupported = true,
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Charge-control access granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Shizuku connected".toCaString(),
                        manager = ManagerBackend.SHIZUKU,
                    ),
                ),
                observation = ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.SHIZUKU),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// On the charger with capture enabled: the charging card renders the live session (the preview above
// shows the same card, in the same slot, off the charger). Also the upgraded title — the preview
// above is the free one, which stays the plain app name.
@AmplyPreview
@Composable
private fun DashboardScreenLiveChargePreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            upgrade = UpgradeSnapshot(isPro = true, isSettled = true),
            batteryReadout = BatteryReadout(
                levelPercent = 78,
                status = android.os.BatteryManager.BATTERY_STATUS_CHARGING,
                plugged = android.os.BatteryManager.BATTERY_PLUGGED_AC,
                temperatureTenthsC = 312,
                voltageMillivolts = 4_100,
                currentNowMicroamps = 2_050_000,
            ),
            stats = StatsDashboardState(
                enabled = true,
                sessionCount = 3,
                live = StatsLiveSession(
                    id = 1,
                    startedAtWallMillis = 0L,
                    startedElapsedRealtimeMillis = 0L,
                    startPercent = 42,
                    partial = true,
                    curve = (0..12).map { i ->
                        ChargeCurvePoint(
                            elapsedFromStartMillis = i * 300_000L,
                            percent = (42 + i * 3).coerceAtMost(100),
                            powerMilliwatts = (18_000 - i * 700).coerceAtLeast(2_000),
                            temperatureTenthsC = 300 + i,
                        )
                    },
                ),
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 8", 36, "preview"),
                adapterName = "Pixel Charge Control".toCaString(),
                adapterId = "pixel",
                supportedPolicies = listOf(
                    ChargePolicy.FixedLimit(80),
                    ChargePolicy.Adaptive,
                    ChargePolicy.Unrestricted,
                ),
                reconnectSupported = true,
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Charge-control access granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Shizuku connected".toCaString(),
                        manager = ManagerBackend.SHIZUKU,
                    ),
                ),
                observation = ChargeObservation.Verified(ChargePolicy.Unrestricted, BackendKind.SHIZUKU),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// Mid-apply: spinner, "Applying…", and the waiting line with the duration hint.
// The hardware-unconfirmed contradiction: an 80% limit was requested well past the settling window,
// the device is plugged and charging, and the HAL never reported the long-life hold.
@AmplyPreview
@Composable
private fun DashboardScreenHwUnconfirmedPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            batteryReadout = BatteryReadout(
                levelPercent = 84,
                status = android.os.BatteryManager.BATTERY_STATUS_CHARGING,
                plugged = android.os.BatteryManager.BATTERY_PLUGGED_AC,
                temperatureTenthsC = 305,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 8", 36, "preview"),
                adapterName = "Pixel Charge Control".toCaString(),
                adapterId = "pixel",
                adapterDetail = "Charging changes take about 15 seconds to reach the hardware".toCaString(),
                supportedPolicies = listOf(
                    ChargePolicy.FixedLimit(80),
                    ChargePolicy.Adaptive,
                    ChargePolicy.Unrestricted,
                ),
                reconnectSupported = true,
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Charge-control access granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = false,
                        granted = false,
                        detail = "Neither Shizuku nor Porter is installed".toCaString(),
                        installed = false,
                    ),
                ),
                observation = ChargeObservation.LastRequested(ChargePolicy.FixedLimit(80)),
                unconfirmedTarget = ChargePolicy.FixedLimit(80),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// The conditional-enforcement state, reproducing the real failure: a Xiaomi 13T sitting at 100% on
// the charger with Adaptive configured and verified. HyperOS engages Intelligent charging only in a
// learned overnight window, so the card must name the mode without claiming it is holding anything —
// no protection checkmark, and a detail line saying the system chooses when it applies.
@AmplyPreview
@Composable
private fun DashboardScreenConditionalPolicyPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            batteryReadout = BatteryReadout(
                levelPercent = 100,
                status = android.os.BatteryManager.BATTERY_STATUS_FULL,
                plugged = android.os.BatteryManager.BATTERY_PLUGGED_AC,
                temperatureTenthsC = 316,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Xiaomi", "23078RKD5G", 35, "preview"),
                adapterName = "Xiaomi charging protection".toCaString(),
                adapterId = "xiaomi-hyperos2-v1",
                adapterDetail = "Setting changes apply immediately; no reconnect needed".toCaString(),
                supportedPolicies = listOf(
                    ChargePolicy.Adaptive,
                    ChargePolicy.Unrestricted,
                ),
                defaultProtectivePolicy = ChargePolicy.Adaptive,
                syncVerification = true,
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Charge-control access granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Shizuku ready".toCaString(),
                        manager = ManagerBackend.SHIZUKU,
                    ),
                ),
                observation = ChargeObservation.Verified(ChargePolicy.Adaptive, BackendKind.SHIZUKU),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
        onOpenConditions = {},
    )
}

@AmplyPreview
@Composable
private fun DashboardScreenApplyingPreview() = PreviewWrapper {
    // Captured once so recomposition doesn't rebuild the pending request and restart the settle clock.
    val requestedAt = remember { System.currentTimeMillis() }
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            // Still charging while the write settles — the reading keeps updating under the spinner.
            batteryReadout = BatteryReadout(
                levelPercent = 79,
                status = android.os.BatteryManager.BATTERY_STATUS_CHARGING,
                temperatureTenthsC = 312,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 8", 36, "preview"),
                adapterName = "Pixel Charge Control".toCaString(),
                adapterId = "pixel",
                supportedPolicies = listOf(
                    ChargePolicy.FixedLimit(80),
                    ChargePolicy.Adaptive,
                    ChargePolicy.Unrestricted,
                ),
                reconnectSupported = true,
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Charge-control access granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Shizuku connected".toCaString(),
                        manager = ManagerBackend.SHIZUKU,
                    ),
                ),
                observation = ChargeObservation.LastRequested(ChargePolicy.FixedLimit(80)),
                pending = PendingRequest(ChargePolicy.FixedLimit(80), requestedAt),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// GrapheneOS plug-latched pending: Unrestricted is configured (verified readback, green check) but
// the hardware still holds the old 80% limit — the replug hint replaces the settling countdown.
@AmplyPreview
@Composable
private fun DashboardScreenAwaitingReplugPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            batteryReadout = BatteryReadout(
                levelPercent = 80,
                status = android.os.BatteryManager.BATTERY_STATUS_NOT_CHARGING,
                plugged = android.os.BatteryManager.BATTERY_PLUGGED_USB,
                temperatureTenthsC = 276,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 9 Pro XL", 37, "preview"),
                adapterName = "GrapheneOS charge limit".toCaString(),
                adapterId = "grapheneos-chargelimit-v1",
                adapterDetail = ("Charging control requires Shizuku or Porter; changes take effect the next " +
                    "time the charger is reconnected").toCaString(),
                supportedPolicies = listOf(
                    ChargePolicy.FixedLimit(80),
                    ChargePolicy.Unrestricted,
                ),
                syncVerification = true,
                // GrapheneOS marks the key @Protected: only the shell UID (Shizuku) can touch it,
                // so the realistic ready state is Shizuku-connected, direct access irrelevant.
                writeRequiresShizuku = true,
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Charge-control access granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Shizuku connected".toCaString(),
                        manager = ManagerBackend.SHIZUKU,
                    ),
                ),
                observation = ChargeObservation.Verified(
                    ChargePolicy.Unrestricted,
                    BackendKind.SHIZUKU,
                ),
                pending = PendingRequest(
                    ChargePolicy.Unrestricted,
                    requestedAt = 1L,
                    awaitingReplug = true,
                ),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// One-time full charge running: session-aware hero plus the trimmed restore card.
@AmplyPreview
@Composable
private fun DashboardScreenSessionActivePreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            session = ChargeSessionRecord(
                restorePolicy = ChargePolicy.FixedLimit(80),
                startedAtMillis = 0L,
                connectedSeen = true,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 8", 36, "preview"),
                adapterName = "Pixel Charge Control".toCaString(),
                adapterId = "pixel",
                supportedPolicies = listOf(
                    ChargePolicy.FixedLimit(80),
                    ChargePolicy.Adaptive,
                    ChargePolicy.Unrestricted,
                ),
                reconnectSupported = true,
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Charge-control access granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Shizuku connected".toCaString(),
                        manager = ManagerBackend.SHIZUKU,
                    ),
                ),
                observation = ChargeObservation.Verified(ChargePolicy.Unrestricted, BackendKind.BATTERY_HARDWARE),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// A session record without confirmed 100% charging (e.g. the override write failed and the record
// is kept for recovery): the hero stays truthful and the full-charge card shows the neutral
// "recorded" wording with the restore action.
@AmplyPreview
@Composable
private fun DashboardScreenSessionRecordedPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            session = ChargeSessionRecord(
                restorePolicy = ChargePolicy.FixedLimit(80),
                startedAtMillis = 0L,
                connectedSeen = false,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 8", 36, "preview"),
                adapterName = "Pixel Charge Control".toCaString(),
                adapterId = "pixel",
                supportedPolicies = listOf(
                    ChargePolicy.FixedLimit(80),
                    ChargePolicy.Adaptive,
                    ChargePolicy.Unrestricted,
                ),
                reconnectSupported = true,
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Charge-control access granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Shizuku connected".toCaString(),
                        manager = ManagerBackend.SHIZUKU,
                    ),
                ),
                observation = ChargeObservation.Unknown("The settings write failed".toCaString()),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// WSS granted via the computer path, Porter installed but not running: no setup guide, and the
// "Better with Porter" banner appears to offer exact readback/diagnostics.
@AmplyPreview
@Composable
private fun DashboardScreenWssOnlyPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 8", 36, "preview"),
                adapterName = "Pixel Charge Control".toCaString(),
                adapterId = "pixel",
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Charge-control access granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = false,
                        granted = false,
                        detail = "Porter is installed but not running".toCaString(),
                        installed = true,
                        manager = ManagerBackend.PORTER,
                    ),
                ),
                observation = ChargeObservation.LastRequested(ChargePolicy.FixedLimit(80)),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

@AmplyPreview
@Composable
private fun DashboardScreenSamsungPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo(
                    "samsung",
                    "SM-X210",
                    36,
                    "preview",
                    oneUiVersion = 80000,
                    protectBatteryProbe = SettingProbe.PRESENT,
                ),
                adapterName = "Samsung battery protection".toCaString(),
                adapterId = "samsung-oneui8-v1",
                supportedPolicies = listOf(
                    ChargePolicy.FixedLimit(80),
                    ChargePolicy.FixedLimit(85),
                    ChargePolicy.FixedLimit(90),
                    ChargePolicy.FixedLimit(95),
                    ChargePolicy.PauseAtFull,
                    ChargePolicy.Unrestricted,
                ),
                reconnectSupported = false,
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "Charge-control access granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = false,
                        granted = false,
                        detail = "Neither Shizuku nor Porter is installed".toCaString(),
                        installed = false,
                    ),
                ),
                observation = ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.DIRECT_WSS),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

@AmplyPreview
@Composable
private fun DashboardScreenOnePlusNeedsShizukuPreview() = PreviewWrapper {
    // OnePlus/ColorOS: state is readable via WSS, but writes need Shizuku or Porter (neither installed
    // here), so the controls are disabled and the manager-required banner shows.
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("OnePlus", "CPH2621", 35, "preview", oplusRomVersion = 15),
                adapterName = "ColorOS charging protection".toCaString(),
                adapterId = "oplus-coloros15-v1",
                supportedPolicies = listOf(
                    ChargePolicy.FixedLimit(80),
                    ChargePolicy.Adaptive,
                    ChargePolicy.Unrestricted,
                ),
                reconnectSupported = false,
                syncVerification = true,
                writeRequiresShizuku = true,
                controlEnabled = true,
                access = AccessSnapshot(
                    direct = BackendStatus(
                        available = true,
                        granted = true,
                        detail = "WRITE_SECURE_SETTINGS granted".toCaString(),
                    ),
                    shizuku = BackendStatus(
                        available = false,
                        granted = false,
                        detail = "Neither Shizuku nor Porter is installed".toCaString(),
                        installed = false,
                    ),
                ),
                observation = ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.DIRECT_WSS),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

@AmplyPreview
@Composable
private fun DashboardScreenUnsupportedPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            // The battery reading still shows on unsupported devices — the hero is now the single
            // permission-free battery surface.
            batteryReadout = BatteryReadout(
                levelPercent = 64,
                status = android.os.BatteryManager.BATTERY_STATUS_DISCHARGING,
                temperatureTenthsC = 305,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Samsung", "SM-S911B", 34, "preview", hasChargingOptimization = false),
                adapterName = "Diagnostics only".toCaString(),
                // A Samsung on an unverified One UI: the lab adapter matched, so the card offers the guided
                // wizard and email.
                adapterId = "samsung-lab",
                controlEnabled = false,
                contributionWanted = true,
                observation = ChargeObservation.Unsupported("This device is not a supported Pixel".toCaString()),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// A LineageOS build nobody has qualified: the adapter matched and the keys are writable, but the
// controls stay off until the user enables them anyway, so the card under the hero is the whole offer.
// The hero says exactly that — an "unsupported device" line here would contradict the card below it.
@AmplyPreview
@Composable
private fun DashboardScreenEnforcementCandidatePreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            batteryReadout = BatteryReadout(
                levelPercent = 71,
                status = android.os.BatteryManager.BATTERY_STATUS_CHARGING,
                plugged = android.os.BatteryManager.BATTERY_PLUGGED_USB,
                temperatureTenthsC = 301,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 6", 36, "preview", hasLineageFeature = true),
                adapterName = "LineageOS charging control".toCaString(),
                adapterId = "lineageos-chargingcontrol-v1",
                controlEnabled = false,
                enforcement = EnforcementStatus.CANDIDATE,
                syncVerification = true,
                writeRequiresShizuku = true,
                access = AccessSnapshot(
                    direct = BackendStatus(true, true, "Charge-control access granted".toCaString()),
                    shizuku = BackendStatus(true, true, "Shizuku ready".toCaString(), manager = ManagerBackend.SHIZUKU),
                ),
                observation = ChargeObservation.Unsupported(
                    // The reason the registry actually publishes for this tier.
                    R.string.adapter_detail_enforcement_candidate.toCaString(),
                ),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// A candidate adapter (Samsung One UI 9): Amply's value mapping for this build is a guess, so control
// stays off with no opt-in, and the guided run in the card under the hero is the only offer.
@AmplyPreview
@Composable
private fun DashboardScreenEnforcementCandidateMappingPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            batteryReadout = BatteryReadout(
                levelPercent = 58,
                status = android.os.BatteryManager.BATTERY_STATUS_CHARGING,
                plugged = android.os.BatteryManager.BATTERY_PLUGGED_AC,
                temperatureTenthsC = 296,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo(
                    "samsung",
                    "SM-F916B",
                    36,
                    "preview",
                    oneUiVersion = 90000,
                    protectBatteryProbe = SettingProbe.PRESENT,
                ),
                adapterName = "Samsung battery protection".toCaString(),
                adapterId = "samsung-oneui9-candidate-v1",
                supportedPolicies = listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted),
                controlEnabled = false,
                enforcement = EnforcementStatus.CANDIDATE,
                candidateMapping = true,
                syncVerification = true,
                access = AccessSnapshot(
                    direct = BackendStatus(true, true, "Charge-control access granted".toCaString()),
                    shizuku = BackendStatus(true, true, "Shizuku ready".toCaString(), manager = ManagerBackend.SHIZUKU),
                ),
                observation = ChargeObservation.Unsupported(
                    R.string.adapter_detail_enforcement_candidate.toCaString(),
                ),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        proveLimitAvailable = true,
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// The same build after it charged past the limit it accepted: control is withdrawn and the report
// affordance appears. The hero names the refutation rather than calling the device unsupported, and
// leaves the paragraph to the card below it.
@AmplyPreview
@Composable
private fun DashboardScreenEnforcementRefutedPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            batteryReadout = BatteryReadout(
                levelPercent = 88,
                status = android.os.BatteryManager.BATTERY_STATUS_CHARGING,
                plugged = android.os.BatteryManager.BATTERY_PLUGGED_USB,
                temperatureTenthsC = 304,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 6", 36, "preview", hasLineageFeature = true),
                adapterName = "LineageOS charging control".toCaString(),
                adapterId = "lineageos-chargingcontrol-v1",
                controlEnabled = false,
                enforcement = EnforcementStatus.REFUTED,
                contributionWanted = true,
                syncVerification = true,
                writeRequiresShizuku = true,
                access = AccessSnapshot(
                    direct = BackendStatus(true, true, "Charge-control access granted".toCaString()),
                    shizuku = BackendStatus(true, true, "Shizuku ready".toCaString(), manager = ManagerBackend.SHIZUKU),
                ),
                observation = ChargeObservation.Unsupported(
                    R.string.adapter_detail_enforcement_refuted.toCaString(),
                ),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}

// Accepted unconfirmed: the controls are live and the limit reads back verified, but nothing here
// shows the cap holding, so the hero shows the shield instead of the green check and says so on its
// own line.
@AmplyPreview
@Composable
private fun DashboardScreenEnforcementUnverifiedPreview() = PreviewWrapper {
    DashboardScreen(
        state = DashboardUiState(
            onboardingComplete = true,
            batteryReadout = BatteryReadout(
                levelPercent = 79,
                status = android.os.BatteryManager.BATTERY_STATUS_CHARGING,
                plugged = android.os.BatteryManager.BATTERY_PLUGGED_USB,
                temperatureTenthsC = 299,
            ),
            charging = ChargingState(
                adapterResolved = true,
                device = DeviceInfo("Google", "Pixel 6", 36, "preview", hasLineageFeature = true),
                adapterName = "LineageOS charging control".toCaString(),
                adapterId = "lineageos-chargingcontrol-v1",
                adapterDetail = "Charging control requires Shizuku on this device".toCaString(),
                supportedPolicies = listOf(
                    ChargePolicy.FixedLimit(80),
                    ChargePolicy.Unrestricted,
                ),
                controlEnabled = true,
                enforcement = EnforcementStatus.UNVERIFIED,
                syncVerification = true,
                writeRequiresShizuku = true,
                access = AccessSnapshot(
                    direct = BackendStatus(true, true, "Charge-control access granted".toCaString()),
                    shizuku = BackendStatus(true, true, "Shizuku ready".toCaString(), manager = ManagerBackend.SHIZUKU),
                ),
                observation = ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.SHIZUKU),
            ),
        ),
        adbCommand = "adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS",
        onRefresh = {},
        onSettings = {},
        onStartFull = {},
        onRestore = {},
        onApply = {},
        onQuickFullChargeChange = {},
        onAlarmEnabledChange = {},
        onAlarmTargetChange = {},
        onFixNotifications = {},
        onOpenConditions = {},
        onOpenBatteryHub = {},
        onRetryCapture = {},
        onStartVerification = {},
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
    )
}
