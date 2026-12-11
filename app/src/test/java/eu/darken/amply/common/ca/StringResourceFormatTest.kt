package eu.darken.amply.common.ca

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.stats.ui.DurationUnits
import eu.darken.amply.stats.ui.StatsFormat
import io.kotest.matchers.shouldBe
import java.util.Locale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Guards the string resources whose runtime formatting a compile pass cannot catch: literal-percent
 * escaping (`%%`) in argument-bearing strings, the completed-recordings plural (including the
 * English zero case, which resolves to the `other` category, not a dedicated `zero` form), and the
 * same resources resolved through translated configurations.
 */
@RunWith(RobolectricTestRunner::class)
class StringResourceFormatTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `charge policy fixed label escapes the literal percent`() {
        ChargePolicy.FixedLimit(80).label.get(context) shouldBe "Limit to 80%"
    }

    @Test
    fun `dashboard and widget fixed labels escape the literal percent`() {
        context.getString(R.string.dashboard_policy_fixed, 80) shouldBe "80% limit"
        context.getString(R.string.widget_label_limited, 80) shouldBe "Limited to 80%"
    }

    @Test
    fun `multi-argument device line formats model and api level`() {
        context.getString(R.string.dashboard_device_line, "Pixel 8", 36) shouldBe "Pixel 8 · Android API 36"
    }

    @Test
    fun `completed-recordings plural covers one, many, and the English zero case`() {
        val res = context.resources
        res.getQuantityString(R.plurals.settings_support_recordings, 1, 1) shouldBe "1 completed recording"
        res.getQuantityString(R.plurals.settings_support_recordings, 2, 2) shouldBe "2 completed recordings"
        res.getQuantityString(R.plurals.settings_support_recordings, 0, 0) shouldBe "0 completed recordings"
    }

    @Test
    fun `russian plural picks one, few and many with the count`() {
        val res = localized("ru").resources
        res.getQuantityString(R.plurals.settings_support_recordings, 1, 1) shouldBe "1 завершённая запись"
        res.getQuantityString(R.plurals.settings_support_recordings, 2, 2) shouldBe "2 завершённые записи"
        res.getQuantityString(R.plurals.settings_support_recordings, 5, 5) shouldBe "5 завершённых записей"
        res.getQuantityString(R.plurals.settings_support_recordings, 21, 21) shouldBe "21 завершённая запись"
    }

    @Test
    fun `translated percent strings render a single percent sign`() {
        val ru = localized("ru")
        ChargePolicy.FixedLimit(80).label.get(ru) shouldBe "Лимит 80%"
        val de = localized("de")
        de.getString(R.string.session_notification_active) shouldBe
            "Der Ladeschutz kehrt bei 100% oder beim Abstecken zurück."
        ChargePolicy.Unrestricted.label.get(de) shouldBe "Unbegrenzt (100%)"
    }

    @Test
    fun `a shared policy label follows the language of each lookup`() {
        val label = ChargePolicy.Unrestricted.label
        label.get(localized("en")) shouldBe "Unrestricted (100%)"
        label.get(localized("ru")) shouldBe "Без ограничений (100%)"
    }

    @Test
    fun `durations use the translated unit patterns`() {
        val ru = localized("ru")
        val units = DurationUnits(
            hoursMinutes = ru.getString(R.string.stats_duration_hours_minutes),
            minutes = ru.getString(R.string.stats_duration_minutes),
            seconds = ru.getString(R.string.stats_duration_seconds),
            locale = Locale.forLanguageTag("ru"),
        )
        StatsFormat.duration(65 * 60_000L, units) shouldBe "1 ч 5 мин"
        StatsFormat.elapsedAxis(45_000, units) shouldBe "45 с"
    }

    private fun localized(languageTag: String): Context {
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.forLanguageTag(languageTag))
        return context.createConfigurationContext(config)
    }
}
