package io.github.lazydroidhost.app

import io.github.lazydroidhost.app.ProblemSource.TUNNEL
import io.github.lazydroidhost.app.ProblemSource.UPDATES
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProblemLogTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = 0L
    private val file by lazy { File(temp.root, "problems.json") }
    private val log by lazy { ProblemLog(file) { time } }

    @Test fun `remembers a problem after it is solved, and after a restart`() {
        time = 1_000
        log.report(TUNNEL, "No network")
        assertEquals(listOf(Problem(TUNNEL, "No network", 1_000)), log.problems.value)
        time = 61_000
        log.report(TUNNEL, null)
        log.report(TUNNEL, null)
        val solved = listOf(Problem(TUNNEL, "No network", 1_000, 61_000))
        assertEquals(solved, log.problems.value)
        assertEquals(solved, ProblemLog(file).problems.value)
    }

    @Test fun `forgets a short interruption`() {
        log.report(TUNNEL, "No network")
        time = 29_999
        log.report(TUNNEL, null)
        assertEquals(emptyList<Problem>(), log.problems.value)
    }

    @Test fun `keeps one problem open per source, with the best message`() {
        log.report(TUNNEL, "Lost", vague = true)
        time = 5
        log.report(UPDATES, "Can't reach GitHub")
        log.report(TUNNEL, "Token rejected")
        log.report(TUNNEL, "Lost", vague = true)
        assertEquals(
            listOf(Problem(UPDATES, "Can't reach GitHub", 5), Problem(TUNNEL, "Token rejected", 0)),
            log.problems.value,
        )
    }

    @Test fun `keeps the last ten, newest first`() {
        repeat(12) {
            log.report(UPDATES, "Problem $it")
            time += 60_000
            log.report(UPDATES, null)
        }
        assertEquals((11 downTo 2).map { "Problem $it" }, log.problems.value.map { it.message })
    }

    @Test fun `starts empty when its file can't be read`() {
        file.writeText("[{broken")
        assertEquals(emptyList<Problem>(), log.problems.value)
    }

    @Test fun `keeps the websites apart`() {
        log.report(UPDATES, "a", site = "one")
        log.report(UPDATES, "b", site = "two")
        time = 60_000
        log.report(UPDATES, null, site = "one")
        assertEquals(listOf("two" to null, "one" to 60_000L), log.problems.value.map { it.site to it.until })
        log.forget("two")
        assertEquals(listOf("one"), log.problems.value.map { it.site })
    }

    @Test fun `gives problems of beta 6 to the first website`() {
        file.writeText("""[{"source":"UPDATES","message":"a","since":1},{"source":"TUNNEL","message":"b","since":1}]""")
        assertEquals(listOf("main", null), log.problems.value.map { it.site })
    }
}
