package eu.darken.amply.main.ui.setup

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Guards which contribution paths an unsupported device is offered. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnsupportedDeviceCardTest {

    @get:Rule
    val compose = createComposeRule()

    private fun string(res: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(res)

    private fun render(showGuidedWizard: Boolean, candidateMapping: Boolean = false) {
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                UnsupportedDeviceCard(
                    platformLabel = "Samsung",
                    showGuidedWizard = showGuidedWizard,
                    candidateMapping = candidateMapping,
                    onOpenWizard = {},
                    onEmail = {},
                    onHelp = {},
                )
            }
        }
    }

    @Test
    fun `the wizard and email paths are offered`() {
        render(showGuidedWizard = true)

        compose.onNodeWithText(string(R.string.setup_unsupported_wizard_action)).assertExists()
        compose.onNodeWithText(string(R.string.setup_unsupported_email_action)).assertExists()
    }

    /** The dashboard offers a candidate the guided check, so "isn't supported" would contradict it. */
    @Test
    fun `a candidate build is asked to help map it, with the same paths`() {
        render(showGuidedWizard = true, candidateMapping = true)

        compose.onNodeWithText(string(R.string.setup_unsupported_candidate_title)).assertExists()
        compose.onNodeWithText(string(R.string.setup_unsupported_candidate_body)).assertExists()
        compose.onNodeWithText(string(R.string.setup_unsupported_title)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.setup_unsupported_wizard_action)).assertExists()
        compose.onNodeWithText(string(R.string.setup_unsupported_email_action)).assertExists()
    }

    @Test
    fun `a mapped-generation device keeps the unsupported copy`() {
        render(showGuidedWizard = true)

        compose.onNodeWithText(string(R.string.setup_unsupported_title)).assertExists()
        compose.onNodeWithText(string(R.string.setup_unsupported_candidate_title)).assertDoesNotExist()
    }

    @Test
    fun `email stays the contribution path where the wizard is withheld`() {
        render(showGuidedWizard = false)

        compose.onNodeWithText(string(R.string.setup_unsupported_wizard_action)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.setup_unsupported_email_action)).assertExists()
    }
}
