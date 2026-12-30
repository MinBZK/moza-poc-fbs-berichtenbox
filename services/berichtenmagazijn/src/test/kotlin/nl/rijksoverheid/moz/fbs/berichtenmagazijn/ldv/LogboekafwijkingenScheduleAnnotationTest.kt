package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import io.quarkus.scheduler.Scheduled
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** De andere tests roepen het bewaren zelf aan; zonder deze valt een verdwenen planning pas in productie op. */
class LogboekafwijkingenScheduleAnnotationTest {

    private val annotation: Scheduled = Logboekafwijkingen::class.java
        .getDeclaredMethod("bewaar")
        .getAnnotation(Scheduled::class.java)

    @Test
    fun `het interval komt uit de configuratie`() {
        assertEquals("{magazijn.logboekafwijkingen.interval}", annotation.every)
    }

    @Test
    fun `een lopende ronde slaat de volgende over`() {
        assertEquals(Scheduled.ConcurrentExecution.SKIP, annotation.concurrentExecution)
    }
}
