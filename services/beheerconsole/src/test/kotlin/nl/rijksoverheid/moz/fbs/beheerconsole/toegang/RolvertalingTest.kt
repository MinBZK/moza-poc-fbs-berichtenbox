package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

class RolvertalingTest {

    private val magazijnA = "magazijn-${Testrollen.MAGAZIJN_A}-"

    companion object {
        @JvmStatic
        fun gevallen(): List<Arguments> = listOf(
            Arguments.of(emptySet<String>(), emptySet<String>()),
            Arguments.of(setOf(Testrollen.STELSEL_MEEKIJKER), setOf(Rol.MEEKIJKER)),
            Arguments.of(setOf(Testrollen.STELSEL_LOGBOEKINZAGE), setOf(Rol.LOGBOEKINZAGE)),
            Arguments.of(setOf(Testrollen.STELSEL_BEHEERDER), setOf(Rol.BEHEERDER, Rol.MEEKIJKER)),
            Arguments.of(setOf(Testrollen.STELSEL_BEHEERDER, Testrollen.STELSEL_LOGBOEKINZAGE), Rol.ALLE),
            Arguments.of(setOf(Testrollen.MAGAZIJN_A_MEEKIJKER, "offline_access", "uma_authorization"), emptySet<String>()),
            Arguments.of(setOf("stelsel-", "stelsel-beheerders", "Stelsel-meekijker", "stelsel-admin"), emptySet<String>()),
            Arguments.of(setOf("meekijker", "beheerder", "logboekinzage"), emptySet<String>()),
        )

        @JvmStatic
        fun afgewezenGevallen(): List<Arguments> = listOf(
            Arguments.of(emptySet<String>(), "stelsel-", emptySet<String>()),
            Arguments.of(setOf(Testrollen.STELSEL_BEHEERDER), "stelsel-", emptySet<String>()),
            Arguments.of(setOf("stelsel-admin"), "stelsel-", setOf("stelsel-admin")),
            Arguments.of(setOf("stelsel-"), "stelsel-", setOf("stelsel-")),
            Arguments.of(setOf("Stelsel-beheerder", "STELSEL-meekijker"), "stelsel-", setOf("Stelsel-beheerder", "STELSEL-meekijker")),
            Arguments.of(
                setOf("Magazijn-${Testrollen.MAGAZIJN_A}-meekijker"),
                "magazijn-${Testrollen.MAGAZIJN_A}-",
                setOf("Magazijn-${Testrollen.MAGAZIJN_A}-meekijker"),
            ),
            Arguments.of(
                setOf(Testrollen.STELSEL_BEHEERDER, Testrollen.MAGAZIJN_A_MEEKIJKER, "offline_access"),
                "stelsel-",
                setOf(Testrollen.MAGAZIJN_A_MEEKIJKER),
            ),
            Arguments.of(
                setOf(Testrollen.MAGAZIJN_A_MEEKIJKER, Testrollen.MAGAZIJN_B_MEEKIJKER, Testrollen.STELSEL_BEHEERDER),
                "magazijn-${Testrollen.MAGAZIJN_A}-",
                setOf(Testrollen.MAGAZIJN_B_MEEKIJKER, Testrollen.STELSEL_BEHEERDER),
            ),
        )
    }

    @ParameterizedTest
    @MethodSource("afgewezenGevallen")
    fun `afgewezen zijn de portaalrollen die hier niet gelden`(uitToken: Set<String>, voorvoegsel: String, verwacht: Set<String>) {
        assertEquals(verwacht, Rolvertaling.afgewezen(uitToken, voorvoegsel))
    }

    @ParameterizedTest
    @MethodSource("gevallen")
    fun `alleen de rollen van dit portaal tellen, zonder voorvoegsel`(uitToken: Set<String>, verwacht: Set<String>) {
        assertEquals(verwacht, Rolvertaling.vertaal(uitToken, "stelsel-"))
    }

    @Test
    fun `een rol van een ander magazijn telt niet`() {
        val uitToken = setOf(Testrollen.MAGAZIJN_B_MEEKIJKER, "magazijn-${Testrollen.MAGAZIJN_B}-beheerder", Testrollen.STELSEL_BEHEERDER)

        assertEquals(emptySet<String>(), Rolvertaling.vertaal(uitToken, magazijnA))
    }

    @Test
    fun `rollen voor meer magazijnen, alleen die van dit magazijn telt`() {
        val uitToken = setOf(Testrollen.MAGAZIJN_A_MEEKIJKER, "magazijn-${Testrollen.MAGAZIJN_B}-beheerder", "magazijn-${Testrollen.MAGAZIJN_B}-logboekinzage")

        assertEquals(setOf(Rol.MEEKIJKER), Rolvertaling.vertaal(uitToken, magazijnA))
    }

    @Test
    fun `logboekinzage omvat geen meekijken`() {
        assertTrue(Rol.MEEKIJKER !in Rolvertaling.vertaal(setOf(Testrollen.STELSEL_LOGBOEKINZAGE), "stelsel-"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", " ", "123", "00000000000000000000", "0000000000000010000a", "000000000000001000000"])
    fun `een magazijnportaal zonder geldige OIN start niet`(oin: String) {
        val fout = assertThrows<IllegalArgumentException> { MagazijnRolvoorvoegsel.geldig(oin) }

        assertTrue(fout.message!!.startsWith("MAGAZIJN_OIN is geen geldige OIN"), fout.message)
    }

    @Test
    fun `een geldige OIN, ook met witruimte`() {
        assertEquals(Testrollen.MAGAZIJN_A, MagazijnRolvoorvoegsel.geldig(" ${Testrollen.MAGAZIJN_A}\n"))
    }
}
