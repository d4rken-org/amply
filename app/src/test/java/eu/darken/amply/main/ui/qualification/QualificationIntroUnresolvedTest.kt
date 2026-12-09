package eu.darken.amply.main.ui.qualification

import android.app.Application
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * `QualificationViewModel.state` publishes `QualificationUiState()` (its `stateIn` initial value) until
 * the first eligibility resolution lands — eligibility null, candidacy not yet known. On a candidate
 * device that first frame must not present the verified-mapping intro or let the user continue past it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QualificationIntroUnresolvedTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `the unresolved first frame shows no verified-mapping intro and cannot continue`() {
        compose.setContent {
            QualificationScreen(
                state = QualificationUiState(),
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

        compose.onNodeWithText(context.getString(R.string.qualification_intro_body)).assertDoesNotExist()
        compose.onAllNodes(hasText(context.getString(R.string.qualification_continue)) and isEnabled())
            .fetchSemanticsNodes().size.let { enabledContinue ->
                if (enabledContinue != 0) throw AssertionError("Continue is enabled before eligibility resolved")
            }
    }
}
