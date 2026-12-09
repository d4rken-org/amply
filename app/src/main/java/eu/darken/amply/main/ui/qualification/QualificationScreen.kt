package eu.darken.amply.main.ui.qualification

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.twotone.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.access.BackendStatus
import eu.darken.amply.charging.core.access.managerName
import eu.darken.amply.charging.core.access.shizuku.ManagerBackend
import eu.darken.amply.charging.core.qualification.AbortReason
import eu.darken.amply.charging.core.qualification.IneligibleReason
import eu.darken.amply.charging.core.qualification.InconclusiveReason
import eu.darken.amply.charging.core.qualification.QualificationProtocol
import eu.darken.amply.charging.core.qualification.QualificationRestorePresentation
import eu.darken.amply.charging.core.qualification.RunEligibility
import eu.darken.amply.charging.core.qualification.RunPhase
import eu.darken.amply.charging.core.qualification.RunShape
import eu.darken.amply.charging.core.qualification.RunTerminal
import eu.darken.amply.common.ca.toCaString
import eu.darken.amply.common.compose.AmplyCodeBlock
import eu.darken.amply.common.compose.AmplyPreview
import eu.darken.amply.common.compose.PreviewWrapper
import eu.darken.amply.common.compose.asComposable

/**
 * The guided qualification run.
 *
 * Pure and state-hoisted like every other screen: it renders [QualificationUiState] and calls back,
 * and in particular it never drives the protocol. The run lives in the foreground service, so the
 * user can leave this screen, lock the phone, or lose the process and come back to a correct view.
 * The copy says so, because a long observation with no visible progress otherwise reads as a hang.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualificationScreen(
    state: QualificationUiState,
    onExit: () -> Unit,
    onRefresh: () -> Unit,
    onOpenShizuku: () -> Unit,
    onAllowShizuku: () -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onDismissResult: () -> Unit,
    onOpenIssue: () -> Unit,
    onCopyReport: () -> Unit,
    onEmail: () -> Unit,
) {
    LaunchedEffect(Unit) { onRefresh() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.qualification_title)) },
                navigationIcon = {
                    IconButton(onClick = onExit) {
                        Icon(
                            Icons.AutoMirrored.TwoTone.ArrowBack,
                            contentDescription = stringResource(R.string.qualification_back),
                        )
                    }
                },
            )
        },
        bottomBar = {
            QualificationBottomBar(
                state = state,
                onBack = onBack,
                onNext = onNext,
                onStart = onStart,
                onCancel = onCancel,
                onDismissResult = onDismissResult,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state.step) {
                QualificationStep.INTRO -> introStep(state.candidate)
                QualificationStep.PRECHECK -> precheckStep(state, onOpenShizuku, onAllowShizuku)
                QualificationStep.RUNNING -> runningStep(state)
                QualificationStep.RESULT -> resultStep(state)
                QualificationStep.DELIVER -> deliverStep(state, onOpenIssue, onCopyReport, onEmail)
            }
        }
    }
}

@Composable
private fun QualificationBottomBar(
    state: QualificationUiState,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onDismissResult: () -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.step == QualificationStep.PRECHECK || state.step == QualificationStep.DELIVER) {
                OutlinedButton(onClick = onBack) {
                    Text(stringResource(R.string.qualification_back))
                }
            }
            Spacer(Modifier.weight(1f))
            when (state.step) {
                QualificationStep.INTRO -> Button(onClick = onNext, enabled = state.candidate != null) {
                    Text(stringResource(R.string.qualification_continue))
                }

                QualificationStep.PRECHECK -> Button(onClick = onStart, enabled = state.eligible) {
                    Text(stringResource(R.string.qualification_start))
                }

                QualificationStep.RUNNING -> OutlinedButton(onClick = onCancel) {
                    Text(stringResource(R.string.qualification_cancel))
                }

                QualificationStep.RESULT -> {
                    TextButton(onClick = onDismissResult) {
                        Text(stringResource(R.string.qualification_done))
                    }
                    Button(onClick = onNext) {
                        Text(stringResource(R.string.qualification_share_result))
                    }
                }

                QualificationStep.DELIVER -> Button(onClick = onDismissResult) {
                    Text(stringResource(R.string.qualification_done))
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun BodyText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * A candidate gets its own intro: the run there asks what the setting does at all, not whether a
 * known limit is enforced, and its first step is turning protection off rather than setting a limit.
 * Until it is known which one applies ([candidate] null) only the title and a neutral line show.
 */
private fun LazyListScope.introStep(candidate: Boolean?) {
    when (candidate) {
        null -> {
            item { SectionTitle(stringResource(R.string.qualification_intro_title)) }
            item { BodyText(stringResource(R.string.qualification_intro_resolving)) }
            return
        }

        true -> {
            item { SectionTitle(stringResource(R.string.qualification_intro_candidate_title)) }
            item { BodyText(stringResource(R.string.qualification_intro_candidate_body)) }
            item { BodyText(stringResource(R.string.qualification_intro_candidate_what_happens)) }
        }

        false -> {
            item { SectionTitle(stringResource(R.string.qualification_intro_title)) }
            item { BodyText(stringResource(R.string.qualification_intro_body)) }
            item { BodyText(stringResource(R.string.qualification_intro_what_happens)) }
        }
    }
    item { BodyText(stringResource(R.string.qualification_intro_restore)) }
}

private fun LazyListScope.precheckStep(
    state: QualificationUiState,
    onOpenShizuku: () -> Unit,
    onAllowShizuku: () -> Unit,
) {
    item { SectionTitle(stringResource(R.string.qualification_precheck_title)) }
    state.precheck?.let { precheck -> item { PrecheckStatusCard(precheck) } }
    when (val eligibility = state.eligibility) {
        null -> item { BodyText(stringResource(R.string.qualification_precheck_checking)) }
        is RunEligibility.Eligible -> {
            item { BodyText(stringResource(R.string.qualification_precheck_ready)) }
            item {
                BodyText(
                    when (eligibility.plan.shape) {
                        RunShape.VARIABLE_CAP -> stringResource(
                            R.string.qualification_precheck_plan_variable,
                            eligibility.plan.lowCap,
                        )

                        RunShape.FIXED_CAP -> if (eligibility.isCandidate) {
                            stringResource(
                                R.string.qualification_precheck_plan_fixed_candidate,
                                QualificationProtocol.candidateStartPercent(eligibility.plan.lowCap),
                                eligibility.plan.lowCap,
                            )
                        } else {
                            stringResource(
                                R.string.qualification_precheck_plan_fixed,
                                eligibility.plan.lowCap,
                            )
                        }
                    },
                )
            }
        }

        is RunEligibility.Ineligible -> {
            item {
                BodyText(
                    eligibility.maxStartPercent
                        ?.let { stringResource(eligibility.reason.messageRes(), it) }
                        ?: stringResource(eligibility.reason.messageRes()),
                )
            }
            when (eligibility.reason) {
                // The run can only restore a setting it can read, and on a candidate only some of
                // the OEM's own choices read as one, so say which to pick.
                IneligibleReason.BASELINE_UNREADABLE -> state.candidateBaselineHint?.let { hint ->
                    item { BodyText(stringResource(hint)) }
                }

                IneligibleReason.ACCESS_NOT_READY -> item {
                    AccessAction(state.shizuku, onOpenShizuku, onAllowShizuku)
                }

                else -> Unit
            }
        }
    }
}

/**
 * The way out of [IneligibleReason.ACCESS_NOT_READY], mirroring the contribution wizard's access
 * card. A ready manager renders nothing: the block is stale and lifts on the next eligibility
 * resolution (see `liveFigures`).
 */
@Composable
private fun AccessAction(
    shizuku: BackendStatus?,
    onOpenShizuku: () -> Unit,
    onAllowShizuku: () -> Unit,
) {
    val managerName = shizuku.managerName().asComposable()
    when {
        shizuku == null || shizuku.ready -> Unit
        !shizuku.installed -> QualificationCard {
            BodyText(stringResource(R.string.qualification_access_not_installed_body))
            Button(onClick = onOpenShizuku) {
                Text(stringResource(R.string.qualification_access_setup_action))
            }
        }

        shizuku.available && !shizuku.granted -> Button(onClick = onAllowShizuku) {
            Text(stringResource(R.string.qualification_access_allow_action, managerName))
        }

        !shizuku.available -> Button(onClick = onOpenShizuku) {
            Text(stringResource(R.string.qualification_access_open_action, managerName))
        }
    }
}

/**
 * The figures behind the verdict: where the battery is, where it has to be, and whether it is moving.
 * Every row is skipped when its value is unknown, so the block can never state something unobserved.
 */
@Composable
private fun PrecheckStatusCard(status: PrecheckStatusUi) {
    val rows = buildList {
        status.currentPercent?.let {
            add(
                stringResource(R.string.qualification_status_label_battery) to
                    stringResource(R.string.qualification_status_value_percent, it),
            )
        }
        status.requiredPercent?.let {
            add(
                stringResource(R.string.qualification_status_label_required) to
                    stringResource(R.string.qualification_status_value_percent, it),
            )
        }
        when (status.charging) {
            true -> add(chargingRow(true))
            // Saying it plainly answers the most common cause of the block on its own; an estimate
            // would be meaningless here anyway.
            false -> add(chargingRow(false))
            null -> Unit
        }
        when (val bucket = status.estimatedMinutes?.let { etaBucket(it) }) {
            is EtaBucket.Minutes -> add(
                stringResource(R.string.qualification_status_label_eta) to
                    stringResource(R.string.qualification_status_value_eta_minutes, bucket.minutes),
            )

            EtaBucket.AboutAnHour -> add(
                stringResource(R.string.qualification_status_label_eta) to
                    stringResource(R.string.qualification_status_value_eta_hour),
            )

            EtaBucket.OverAnHour -> add(
                stringResource(R.string.qualification_status_label_eta) to
                    stringResource(R.string.qualification_status_value_eta_over_hour),
            )

            null -> Unit
        }
    }
    if (rows.isEmpty()) return
    QualificationCard {
        rows.forEach { (label, value) -> LabelledValue(label = label, value = value) }
    }
}

/** The tri-state charging row, worded the same wherever it appears. */
@Composable
private fun chargingRow(charging: Boolean): Pair<String, String> =
    stringResource(R.string.qualification_status_label_charging) to stringResource(
        if (charging) {
            R.string.qualification_status_value_charging_yes
        } else {
            R.string.qualification_status_value_charging_no
        },
    )

private fun LazyListScope.runningStep(state: QualificationUiState) {
    val run = state.run
    item { SectionTitle(stringResource(R.string.qualification_running_title)) }
    if (run == null) {
        item { BodyText(stringResource(R.string.qualification_precheck_checking)) }
        return
    }
    item {
        val message = runMessage(run)
        BodyText(
            message.percent
                ?.let { stringResource(message.messageRes, it) }
                ?: stringResource(message.messageRes),
        )
    }
    item { RunProgressCard(run) }
    item { BodyText(stringResource(R.string.qualification_running_leave_hint)) }
}

/**
 * Where the run is: which of its steps is running, how far into that step's budget it is, and the two
 * live readings a user can act on. The step caption is what makes the bar mean anything — it fills
 * once per phase and starts over, so on its own it reads as no progress at all.
 */
@Composable
private fun RunProgressCard(run: RunProgressUi) {
    QualificationCard {
        runStep(run.phase, run.shape, run.candidate, run.lowCap)?.let { step ->
            Text(
                stringResource(
                    R.string.qualification_running_step,
                    step.index,
                    step.total,
                    step.namePercent
                        ?.let { stringResource(step.nameRes, it) }
                        ?: stringResource(step.nameRes),
                ),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        val fraction = if (run.phaseBudgetMillis <= 0) {
            0f
        } else {
            (run.phaseElapsedMillis.toFloat() / run.phaseBudgetMillis).coerceIn(0f, 1f)
        }
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        run.percent?.let {
            LabelledValue(
                label = stringResource(R.string.qualification_status_label_battery),
                value = stringResource(R.string.qualification_status_value_percent, it),
            )
        }
        // Same rule as the pre-check block: an unobserved charging state is left out rather than
        // rendered as a dash or, worse, as "not charging".
        run.charging?.let {
            val (label, value) = chargingRow(it)
            LabelledValue(label = label, value = value)
        }
    }
}

private fun LazyListScope.resultStep(state: QualificationUiState) {
    item {
        QualificationCard(
            title = stringResource(state.outcome.titleRes()),
            titleStyle = MaterialTheme.typography.titleLarge,
        ) {}
    }
    item { BodyText(stringResource(state.outcome.bodyRes())) }
    // Its own line rather than a sentence inside each body: the close-out can fail, and then the
    // setting is still on the run's experimental value with boot recovery owing the write. Which of
    // the two lines belongs here — or neither — is decided at the close-out, which is the only place
    // that knows whether a write was made at all.
    restoreLineRes(state.restorePresentation)?.let { item { BodyText(stringResource(it)) } }
}

@StringRes
private fun restoreLineRes(presentation: QualificationRestorePresentation): Int? = when (presentation) {
    QualificationRestorePresentation.APPLIED -> R.string.qualification_result_restore_done
    QualificationRestorePresentation.PENDING -> R.string.qualification_result_restore_pending
    QualificationRestorePresentation.OMIT -> null
}

private fun LazyListScope.deliverStep(
    state: QualificationUiState,
    onOpenIssue: () -> Unit,
    onCopyReport: () -> Unit,
    onEmail: () -> Unit,
) {
    item { SectionTitle(stringResource(R.string.qualification_deliver_title)) }
    item { BodyText(stringResource(R.string.qualification_deliver_body)) }
    item {
        QualificationCard {
            AmplyCodeBlock(text = state.reportText, maxHeight = 260.dp)
        }
    }
    item {
        Button(onClick = onOpenIssue, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.qualification_open_issue))
        }
    }
    item {
        OutlinedButton(onClick = onCopyReport, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.qualification_copy_report))
        }
    }
    item {
        TextButton(onClick = onEmail, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.qualification_email))
        }
    }
}

internal fun IneligibleReason.messageRes(): Int = when (this) {
    IneligibleReason.NO_ADAPTER -> R.string.qualification_blocked_no_adapter
    IneligibleReason.NOTHING_TO_PROVE -> R.string.qualification_blocked_nothing_to_prove
    IneligibleReason.CONTROL_UNAVAILABLE -> R.string.qualification_blocked_control_unavailable
    IneligibleReason.REFUTED -> R.string.qualification_blocked_refuted
    IneligibleReason.LATCHES_AT_PLUG -> R.string.qualification_blocked_latches_at_plug
    IneligibleReason.NO_TESTABLE_CAP -> R.string.qualification_blocked_no_testable_cap
    IneligibleReason.ACCESS_NOT_READY -> R.string.qualification_blocked_access
    IneligibleReason.SESSION_ACTIVE -> R.string.qualification_blocked_session
    IneligibleReason.RECOVERY_PENDING -> R.string.qualification_blocked_recovery
    IneligibleReason.NOT_CHARGING -> R.string.qualification_blocked_not_charging
    IneligibleReason.BATTERY_LEVEL -> R.string.qualification_blocked_battery_level
    IneligibleReason.BATTERY_TOO_FULL -> R.string.qualification_blocked_battery_too_full
    IneligibleReason.RULE_ACTIVE -> R.string.qualification_blocked_rule_active
    IneligibleReason.BASELINE_UNREADABLE -> R.string.qualification_blocked_baseline_unreadable
    IneligibleReason.ABOVE_APPROACH_START -> R.string.qualification_blocked_above_approach_start
}

internal fun RunTerminal?.titleRes(): Int = when (this) {
    is RunTerminal.Passed -> R.string.qualification_result_passed_title
    is RunTerminal.Refuted -> R.string.qualification_result_refuted_title
    is RunTerminal.Inconclusive -> R.string.qualification_result_inconclusive_title
    is RunTerminal.Aborted -> R.string.qualification_result_aborted_title
    null -> R.string.qualification_result_inconclusive_title
}

internal fun RunTerminal?.bodyRes(): Int = when (this) {
    is RunTerminal.Passed -> R.string.qualification_result_passed_body
    is RunTerminal.Refuted -> R.string.qualification_result_refuted_body
    is RunTerminal.Inconclusive -> when (reason) {
        InconclusiveReason.NO_CUT -> R.string.qualification_result_no_cut_body
        InconclusiveReason.NO_RESUME -> R.string.qualification_result_no_resume_body
        InconclusiveReason.NO_RECUT -> R.string.qualification_result_no_recut_body
        InconclusiveReason.CAP_MISMATCH -> R.string.qualification_result_cap_mismatch_body
        InconclusiveReason.NO_SIGNAL -> R.string.qualification_result_no_signal_body
        InconclusiveReason.NEAR_FULL -> R.string.qualification_result_near_full_body
        InconclusiveReason.CHARGE_UP_TIMEOUT -> R.string.qualification_result_charge_up_body
        InconclusiveReason.NO_BASELINE -> R.string.qualification_result_no_baseline_body
        InconclusiveReason.SIGNAL_TOO_COARSE -> R.string.qualification_result_signal_too_coarse_body
        InconclusiveReason.PRECONDITION_TIMEOUT -> R.string.qualification_result_precondition_body
        InconclusiveReason.PLUG_SIGNAL_LOST_AT_CUT -> R.string.qualification_result_plug_signal_lost_body
        InconclusiveReason.APPROACH_OVERSHOT -> R.string.qualification_result_approach_overshot_body
        InconclusiveReason.NO_APPROACH -> R.string.qualification_result_no_approach_body
    }

    is RunTerminal.Aborted -> when (reason) {
        AbortReason.UNPLUGGED -> R.string.qualification_result_unplugged_body
        AbortReason.CONFIGURATION_DRIFT -> R.string.qualification_result_drift_body
        AbortReason.WRITE_FAILED -> R.string.qualification_result_write_failed_body
        AbortReason.SESSION_STARTED -> R.string.qualification_result_session_body
        AbortReason.USER_CANCELLED -> R.string.qualification_result_cancelled_body
        AbortReason.RUN_CEILING -> R.string.qualification_result_ceiling_body
        AbortReason.PROCESS_DEATH -> R.string.qualification_result_process_death_body
        AbortReason.SERVICE_UNAVAILABLE -> R.string.qualification_result_service_unavailable_body
        AbortReason.FINALIZATION_INTERRUPTED -> R.string.qualification_result_finalization_body
    }

    null -> R.string.qualification_result_inconclusive_title
}

@AmplyPreview
@Composable
private fun QualificationScreenIntroPreview() = PreviewWrapper {
    PreviewScreen(QualificationUiState(step = QualificationStep.INTRO, candidate = false))
}

// The first frame, before adapter selection has said which intro applies: no copy to commit to yet.
@AmplyPreview
@Composable
private fun QualificationScreenIntroResolvingPreview() = PreviewWrapper {
    PreviewScreen(QualificationUiState(step = QualificationStep.INTRO))
}

// Mid-phase, mid-run: the step caption, the bar it explains, and the two readings that survived the
// cut. This is the view a user stares at for most of an hour.
@AmplyPreview
@Composable
private fun QualificationScreenRunningPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.RUNNING,
            run = RunProgressUi(
                phase = RunPhase.CUT_1,
                shape = RunShape.VARIABLE_CAP,
                lowCap = 70,
                candidate = false,
                elapsedMillis = 8 * 60_000L,
                phaseElapsedMillis = 5 * 60_000L,
                phaseBudgetMillis = 25 * 60_000L,
                percent = 80,
                charging = false,
                commanded = ChargePolicy.FixedLimit(70),
                commandAcked = true,
            ),
        ),
    )
}

// A fixed-cap run counts one step more, because it has to charge up to the cap first.
@AmplyPreview
@Composable
private fun QualificationScreenChargeUpPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.RUNNING,
            run = RunProgressUi(
                phase = RunPhase.CHARGE_UP,
                shape = RunShape.FIXED_CAP,
                lowCap = 80,
                candidate = false,
                elapsedMillis = 22 * 60_000L,
                phaseElapsedMillis = 22 * 60_000L,
                phaseBudgetMillis = 120 * 60_000L,
                percent = 68,
                charging = true,
                commanded = ChargePolicy.Unrestricted,
                commandAcked = true,
            ),
        ),
    )
}

// The write for this phase has not been acknowledged yet, so the screen says what it is doing rather
// than the phase's own sentence, which describes a limit that is already set.
@AmplyPreview
@Composable
private fun QualificationScreenApplyingPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.RUNNING,
            run = RunProgressUi(
                phase = RunPhase.CUT_1,
                shape = RunShape.VARIABLE_CAP,
                lowCap = 70,
                candidate = false,
                elapsedMillis = 8 * 60_000L,
                phaseElapsedMillis = 4_000L,
                phaseBudgetMillis = 25 * 60_000L,
                percent = 80,
                charging = true,
                commanded = ChargePolicy.FixedLimit(70),
                commandAcked = false,
            ),
        ),
    )
}

@AmplyPreview
@Composable
private fun QualificationScreenBlockedPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.PRECHECK,
            eligibility = RunEligibility.Ineligible(IneligibleReason.NOT_CHARGING),
        ),
    )
}

@AmplyPreview
@Composable
private fun QualificationScreenBlockedOnBatteryPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.PRECHECK,
            eligibility = RunEligibility.Ineligible(IneligibleReason.BATTERY_LEVEL, requiredPercent = 73),
            precheck = PrecheckStatusUi(
                currentPercent = 64,
                requiredPercent = 73,
                charging = true,
                estimatedMinutes = 43,
            ),
        ),
    )
}

// A candidate adapter: Amply doesn't know what the build's setting does, so the intro describes a run
// that switches protection off first and then watches charging stop at 80%.
@AmplyPreview
@Composable
private fun QualificationScreenCandidateIntroPreview() = PreviewWrapper {
    PreviewScreen(QualificationUiState(step = QualificationStep.INTRO, candidate = true))
}

// The candidate's current setting doesn't read as one Amply could restore, so the screen says which
// native choice to make.
@AmplyPreview
@Composable
private fun QualificationScreenCandidateBaselinePreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.PRECHECK,
            eligibility = RunEligibility.Ineligible(IneligibleReason.BASELINE_UNREADABLE),
            candidate = true,
            candidateBaselineHint = R.string.adapter_candidate_hint_samsung_oneui9,
            precheck = PrecheckStatusUi(currentPercent = 52, charging = true),
        ),
    )
}

// A candidate run has to watch the battery climb into the cap, so it can't start this high.
@AmplyPreview
@Composable
private fun QualificationScreenCandidateTooHighPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.PRECHECK,
            eligibility = RunEligibility.Ineligible(IneligibleReason.ABOVE_APPROACH_START, maxStartPercent = 65),
            candidate = true,
            precheck = PrecheckStatusUi(currentPercent = 72, charging = true),
        ),
    )
}

// Porter is running but hasn't granted Amply yet: the block comes with the button that fixes it.
@AmplyPreview
@Composable
private fun QualificationScreenAccessPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.PRECHECK,
            eligibility = RunEligibility.Ineligible(IneligibleReason.ACCESS_NOT_READY),
            candidate = true,
            shizuku = BackendStatus(
                available = true,
                granted = false,
                detail = "Porter permission not granted".toCaString(),
                manager = ManagerBackend.PORTER,
            ),
            precheck = PrecheckStatusUi(currentPercent = 48, charging = true),
        ),
    )
}

// A candidate charges up with the limit off to a level well under the cap, so the first cut can be
// watched from below.
@AmplyPreview
@Composable
private fun QualificationScreenCandidateChargeUpPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.RUNNING,
            candidate = true,
            run = RunProgressUi(
                phase = RunPhase.CHARGE_UP,
                shape = RunShape.FIXED_CAP,
                lowCap = 80,
                candidate = true,
                elapsedMillis = 14 * 60_000L,
                phaseElapsedMillis = 14 * 60_000L,
                phaseBudgetMillis = phaseBudgetMillis(RunPhase.CHARGE_UP, candidate = true),
                percent = 58,
                charging = true,
                commanded = ChargePolicy.Unrestricted,
                commandAcked = true,
            ),
        ),
    )
}

// A candidate's first cut waits for the battery to climb into the cap too, so its bar runs against
// the longer candidate budget.
@AmplyPreview
@Composable
private fun QualificationScreenCandidateRunningPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.RUNNING,
            candidate = true,
            run = RunProgressUi(
                phase = RunPhase.CUT_1,
                shape = RunShape.FIXED_CAP,
                lowCap = 80,
                candidate = true,
                elapsedMillis = 52 * 60_000L,
                phaseElapsedMillis = 38 * 60_000L,
                phaseBudgetMillis = phaseBudgetMillis(RunPhase.CUT_1, candidate = true),
                percent = 74,
                charging = true,
                commanded = ChargePolicy.FixedLimit(80),
                commandAcked = true,
            ),
        ),
    )
}

@AmplyPreview
@Composable
private fun QualificationScreenNoApproachPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.RESULT,
            outcome = RunTerminal.Inconclusive(InconclusiveReason.NO_APPROACH),
            restorePresentation = QualificationRestorePresentation.APPLIED,
            candidate = true,
        ),
    )
}

@AmplyPreview
@Composable
private fun QualificationScreenResultPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.RESULT,
            outcome = RunTerminal.Passed,
            restorePresentation = QualificationRestorePresentation.APPLIED,
        ),
    )
}

// The close-out could not write the user's setting back, so the result says what happened instead of
// claiming it is done — and points at the setting, because nothing on this screen can promise a retry.
@AmplyPreview
@Composable
private fun QualificationScreenResultUnrestoredPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.RESULT,
            outcome = RunTerminal.Aborted(AbortReason.USER_CANCELLED),
            restorePresentation = QualificationRestorePresentation.PENDING,
        ),
    )
}

@AmplyPreview
@Composable
private fun QualificationScreenDeliverPreview() = PreviewWrapper {
    PreviewScreen(
        QualificationUiState(
            step = QualificationStep.DELIVER,
            outcome = RunTerminal.Passed,
            restorePresentation = QualificationRestorePresentation.APPLIED,
            reportText = """
                Amply qualification report
                result: PASSED
                adapter: lineage-charging-v1
                cap: 70%
                phases: BASELINE, CUT_1, RESUME, CUT_2
            """.trimIndent(),
        ),
    )
}

@Composable
private fun PreviewScreen(state: QualificationUiState) {
    QualificationScreen(
        state = state,
        onExit = {},
        onRefresh = {},
        onOpenShizuku = {},
        onAllowShizuku = {},
        onStart = {},
        onCancel = {},
        onNext = {},
        onBack = {},
        onDismissResult = {},
        onOpenIssue = {},
        onCopyReport = {},
        onEmail = {},
    )
}
