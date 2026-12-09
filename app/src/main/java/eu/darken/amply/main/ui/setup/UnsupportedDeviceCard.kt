package eu.darken.amply.main.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.twotone.OpenInNew
import androidx.compose.material.icons.twotone.Email
import androidx.compose.material.icons.twotone.Info
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.darken.amply.R
import eu.darken.amply.common.ca.toCaString
import eu.darken.amply.common.compose.AmplyCard
import eu.darken.amply.common.compose.AmplyCardDefaults
import eu.darken.amply.common.compose.AmplyCardHeader
import eu.darken.amply.common.compose.AmplyCardTone
import eu.darken.amply.charging.core.access.BackendStatus
import eu.darken.amply.charging.core.access.managerName
import eu.darken.amply.charging.core.access.shizuku.ManagerBackend
import eu.darken.amply.common.compose.AmplyPreview
import eu.darken.amply.common.compose.PreviewWrapper
import eu.darken.amply.common.compose.asComposable

/**
 * Shown on the dashboard when a device is unsupported but a useful support
 * contribution (see [eu.darken.amply.charging.core.adapter.AdapterSupport.contributionWanted]).
 * Explains the situation in plain language and offers the guided wizard, or a prefilled email.
 *
 * [platformLabel] names whatever is actually unmapped, which is not always the manufacturer: on a
 * custom ROM the hardware vendor may well be supported already (a LineageOS Pixel would otherwise be
 * told "not mapped for Google devices", which is false), so the caller passes the ROM there instead.
 *
 * [candidateMapping] is a candidate adapter's device, which the dashboard is already offering the
 * guided check for: "isn't supported" would contradict that offer, so the card asks for help mapping
 * the build's other modes instead, with the same actions.
 */
@Composable
fun UnsupportedDeviceCard(
    modifier: Modifier = Modifier,
    platformLabel: String,
    showGuidedWizard: Boolean = true,
    candidateMapping: Boolean = false,
    /** Null while access is still being probed — renders no action rather than guessing at a state. */
    shizuku: BackendStatus? = null,
    onOpenWizard: () -> Unit,
    onAllowShizuku: () -> Unit = {},
    onOpenShizuku: () -> Unit = {},
    onEmail: () -> Unit,
    onHelp: () -> Unit,
) {
    AmplyCard(
        modifier = modifier,
        tone = AmplyCardTone.SurfaceHigh,
        verticalArrangement = Arrangement.spacedBy(AmplyCardDefaults.ItemSpacing),
    ) {
        AmplyCardHeader(
            title = stringResource(
                if (candidateMapping) R.string.setup_unsupported_candidate_title else R.string.setup_unsupported_title,
            ),
            icon = Icons.TwoTone.Info,
            titleStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        Text(
            text = if (candidateMapping) {
                stringResource(R.string.setup_unsupported_candidate_body)
            } else {
                stringResource(R.string.setup_unsupported_body, platformLabel)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        // Primary path: the guided wizard, which produces the far more useful setting-discovery report.
        // Hidden where a settings diff can find nothing (see AdapterSupport.guidedCaptureUseful) — offering it
        // there would walk the user through a capture that always diffs to empty and cannot be delivered.
        if (showGuidedWizard) {
            Button(
                onClick = onOpenWizard,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.AutoMirrored.TwoTone.OpenInNew, contentDescription = null)
                Text(
                    stringResource(R.string.setup_unsupported_wizard_action),
                    Modifier.padding(start = 8.dp),
                )
            }
        }
        // Where the guided wizard is withheld it was also the only place these users could grant Shizuku — and the
        // probe that enriches their report needs it. The action must match the actual state: requesting permission
        // is a no-op while the server is stopped (ShizukuController returns false immediately), so a stopped or
        // absent Shizuku has to send the user to the app instead of showing a button that silently fails.
        if (!showGuidedWizard && shizuku?.ready != true) {
            Text(
                text = stringResource(R.string.setup_unsupported_probe_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val managerName = shizuku.managerName().asComposable()
            when {
                shizuku == null -> Unit
                !shizuku.installed -> OutlinedButton(
                    onClick = onOpenShizuku,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.contribution_install_shizuku))
                }
                shizuku.available && !shizuku.granted -> OutlinedButton(
                    onClick = onAllowShizuku,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.setup_unsupported_allow_shizuku_action, managerName))
                }
                else -> OutlinedButton(
                    onClick = onOpenShizuku,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.contribution_open_shizuku, managerName))
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))

        Text(
            text = stringResource(R.string.setup_unsupported_email_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = onEmail,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.TwoTone.Email, contentDescription = null)
            Text(
                stringResource(R.string.setup_unsupported_email_action),
                Modifier.padding(start = 8.dp),
            )
        }
        TextButton(onClick = onHelp, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.setup_unsupported_help_action))
        }
    }
}

@AmplyPreview
@Composable
private fun UnsupportedDeviceCardPreview() = PreviewWrapper {
    UnsupportedDeviceCard(
        modifier = Modifier.padding(16.dp),
        platformLabel = "Samsung",
        onOpenWizard = {},
        onEmail = {},
        onHelp = {},
    )
}

/** A candidate build: the dashboard already offers the guided check, so this card asks for the other modes. */
@AmplyPreview
@Composable
private fun UnsupportedDeviceCardCandidatePreview() = PreviewWrapper {
    UnsupportedDeviceCard(
        modifier = Modifier.padding(16.dp),
        platformLabel = "Samsung",
        candidateMapping = true,
        onOpenWizard = {},
        onEmail = {},
        onHelp = {},
    )
}

/**
 * The custom-ROM shape: the guided wizard is withheld (a settings diff can discover nothing there), which leaves
 * this card carrying the Shizuku connect step itself.
 */
@AmplyPreview
@Composable
private fun UnsupportedDeviceCardLineagePreview() = PreviewWrapper {
    UnsupportedDeviceCard(
        modifier = Modifier.padding(16.dp),
        platformLabel = "LineageOS",
        showGuidedWizard = false,
        shizuku = BackendStatus(
            available = false,
            granted = false,
            installed = true,
            detail = "Porter is installed but not running".toCaString(),
            manager = ManagerBackend.PORTER,
        ),
        onOpenWizard = {},
        onEmail = {},
        onHelp = {},
    )
}
