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

    private fun render(showGuidedWizard: Boolean) {
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                UnsupportedDeviceCard(
                    platformLabel = "Samsung",
                    showGuidedWizard = showGuidedWizard,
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

    @Test
    fun `email stays the contribution path where the wizard is withheld`() {
        render(showGuidedWizard = false)

        compose.onNodeWithText(string(R.string.setup_unsupported_wizard_action)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.setup_unsupported_email_action)).assertExists()
    }
}
