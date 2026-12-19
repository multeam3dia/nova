package de.nova.player

import de.nova.player.metadata.MappedMalEpisode
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.skip.SkipDiagnose
import de.nova.player.skip.SkipResult
import de.nova.player.skip.SkipStamp
import de.nova.player.skip.SkipType
import org.junit.Assert.assertEquals
import org.junit.Test

class SkipDiagnoseTest {

    @Test
    fun lineShowsResolvedIdMappingAndProvider() {
        val mapped = MappedMalEpisode(
            malId = 25777,
            episode = 3,
            absoluteEpisode = 28,
            season = 2,
            number = 4,
            ruleApplied = true
        )
        val result = SkipResult(listOf(SkipStamp(SkipType.OPENING, 0, 1000)), "AniSkip", cached = false)
        assertEquals(
            "MAL-ID aufgelöst: 16498; Zuordnung: MAL 25777, Folge 3 " +
                "(S2/E4, absolut 28); TheIntroDB: S1/E46; IntroDB: S2/E18; Zeiten: AniSkip",
            SkipDiagnose.line(
                16498, mapped, ServiceEpisode(1, 46), ServiceEpisode(2, 18), result
            )
        )
    }

    @Test
    fun lineShowsMissingMalIdAndCache() {
        val result = SkipResult(listOf(SkipStamp(SkipType.INTRO, 0, 1000)), "TheIntroDB", cached = true)
        assertEquals(
            "MAL-ID aufgelöst: fehlt; Zuordnung: keine; TheIntroDB: keine; IntroDB: keine; " +
                "Zeiten: TheIntroDB (Cache)",
            SkipDiagnose.line(null, null, null, null, result)
        )
    }

    @Test
    fun timeoutLineKeepsResolvedIdAndMapping() {
        val mapped = MappedMalEpisode(25777, 3, 28, 2, 4, true)
        assertEquals(
            "MAL-ID aufgelöst: 16498; Zuordnung: MAL 25777, Folge 3 " +
                "(S2/E4, absolut 28); TheIntroDB: S1/E46; IntroDB: S2/E18; " +
                "Zeiten: Zeitüberschreitung",
            SkipDiagnose.timeoutLine(
                16498, mapped, ServiceEpisode(1, 46), ServiceEpisode(2, 18)
            )
        )
    }

    @Test
    fun lineShowsNoTimes() {
        val result = SkipResult(emptyList(), null, cached = false)
        assertEquals(
            "MAL-ID aufgelöst: 235; Zuordnung: keine; TheIntroDB: keine; IntroDB: keine; Zeiten: keine",
            SkipDiagnose.line(235, null, null, null, result)
        )
    }
}
