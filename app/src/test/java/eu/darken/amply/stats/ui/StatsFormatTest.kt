package eu.darken.amply.stats.ui

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import java.time.ZoneId
import java.util.Locale
import org.junit.jupiter.api.Test

class StatsFormatTest {

    // 2021-01-01T00:00:00Z
    private val millis = 1_609_459_200_000L

    @Test
    fun `dateTime honours the zone and locale per call`() {
        val utc = StatsFormat.dateTime(millis, ZoneId.of("UTC"), Locale.US)
        val tokyo = StatsFormat.dateTime(millis, ZoneId.of("Asia/Tokyo"), Locale.US)
        utc shouldContain "2021"
        // Same instant, different zone → different rendered time (Tokyo is +9h).
        utc shouldNotBe tokyo
    }

    @Test
    fun `percentSpan formats a min to max range and is null-safe`() {
        StatsFormat.percentSpan(42, 100) shouldBe "42→100%"
        StatsFormat.percentSpan(null, 100) shouldBe null
        StatsFormat.percentSpan(42, null) shouldBe null
    }

    private val english = DurationUnits("%1\$dh %2\$dm", "%1\$dm", "%1\$ds", Locale.US)

    @Test
    fun `elapsedAxis shows seconds under a minute, minutes above`() {
        StatsFormat.elapsedAxis(-5, english) shouldBe "0s"
        StatsFormat.elapsedAxis(0, english) shouldBe "0s"
        StatsFormat.elapsedAxis(45_000, english) shouldBe "45s"
        StatsFormat.elapsedAxis(90_000, english) shouldBe "1m"
    }

    @Test
    fun `duration fills the unit patterns and never rolls over into days`() {
        StatsFormat.duration(null, english) shouldBe null
        StatsFormat.duration(-1, english) shouldBe null
        StatsFormat.duration(5 * 60_000L, english) shouldBe "5m"
        StatsFormat.duration(72 * 60_000L, english) shouldBe "1h 12m"
        StatsFormat.duration((123 * 60 + 59) * 60_000L, english) shouldBe "123h 59m"
        StatsFormat.duration(65 * 60_000L, DurationUnits("%1\$d ч %2\$d мин", "%1\$d мин", "%1\$d с", Locale("ru"))) shouldBe
            "1 ч 5 мин"
    }

    @Test
    fun `power and temperature spans carry units and are null-safe`() {
        StatsFormat.powerSpan(null, 10_000) shouldBe null
        StatsFormat.powerSpan(1_500, 25_000)!! shouldContain "W"
        StatsFormat.temperatureSpan(null, 300) shouldBe null
        StatsFormat.temperatureSpan(280, 340)!! shouldContain "°C"
    }
}
