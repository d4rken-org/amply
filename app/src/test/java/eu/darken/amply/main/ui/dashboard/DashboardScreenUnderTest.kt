package eu.darken.amply.main.ui.dashboard

import androidx.compose.runtime.Composable

/**
 * The screen takes ~30 callbacks; funnel fixtures through one renderer so a test only describes the
 * state and the callbacks it actually asserts on.
 */
@Composable
internal fun DashboardScreenUnderTest(
    state: DashboardUiState,
    onOpenShizuku: () -> Unit = {},
    onAllowShizuku: () -> Unit = {},
    onUpgrade: () -> Unit = {},
    onStartVerification: () -> Unit = {},
    onProveLimit: () -> Unit = {},
    proveLimitAvailable: Boolean = false,
) {
    DashboardScreen(
        state = state,
        adbCommand = "",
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
        onStartVerification = onStartVerification,
        onProveLimit = onProveLimit,
        proveLimitAvailable = proveLimitAvailable,
        onPinWidget = {},
        onAddTile = {},
        onDismissQuickAccess = {},
        onDismissInterruption = {},
        onNativeSettings = {},
        onOpenShizuku = onOpenShizuku,
        onAllowShizuku = onAllowShizuku,
        onGrantWss = {},
        onCopyAdb = {},
        onCopyWebUsbLink = {},
        onOpenContribution = {},
        onEmailSupport = {},
        onHelp = {},
        onUpgrade = onUpgrade,
    )
}
