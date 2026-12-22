package nl.rijksoverheid.moz.fbs.berichtenmagazijn.database

import io.quarkus.scheduler.Scheduled
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** De andere tests roepen de meting zelf aan; zonder deze valt een verdwenen planning pas in productie op. */
class DatabaseMetingScheduleAnnotationTest {

    private val annotation: Scheduled = DatabaseMeting::class.java
        .getDeclaredMethod("meet")
        .getAnnotation(Scheduled::class.java)

    @Test
    fun `het interval komt uit de configuratie`() {
        assertEquals("{magazijn.database.meting.interval}", annotation.every)
    }

    // Een trage meting mag niet per ronde een connection extra vasthouden.
    @Test
    fun `een lopende meting slaat de volgende ronde over`() {
        assertEquals(Scheduled.ConcurrentExecution.SKIP, annotation.concurrentExecution)
    }
}
