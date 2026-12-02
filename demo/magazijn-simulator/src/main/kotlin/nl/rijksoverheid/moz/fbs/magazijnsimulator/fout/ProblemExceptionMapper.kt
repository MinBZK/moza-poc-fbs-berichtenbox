package nl.rijksoverheid.moz.fbs.magazijnsimulator.fout

import com.fasterxml.jackson.core.JsonProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.ext.ExceptionMapper
import jakarta.ws.rs.ext.Provider
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import nl.rijksoverheid.moz.fbs.kern.exception.FrameworkfoutDetail
import nl.rijksoverheid.moz.fbs.magazijnsimulator.api.model.Problem
import nl.rijksoverheid.moz.fbs.magazijnsimulator.magazijn.MagazijnContext
import org.jboss.logging.Logger
import java.util.UUID

/**
 * Zorgt dat elke [WebApplicationException] als `problem+json` bij de client aankomt.
 *
 * Draagt de exception al een Problem-response — zoals de resources die zelf opbouwen — dan gaat die
 * ongewijzigd door. Alleen voor exceptions die ergens anders vandaan komen (Quarkus zelf, een
 * bibliotheek) wordt er alsnog een Problem omheen gezet, zodat er geen HTML-foutpagina of lege body
 * naar buiten lekt.
 *
 * Deze mapper is bovendien nodig omdat [UncaughtExceptionMapper] op `Throwable` staat: zonder een
 * specifiekere mapper voor [WebApplicationException] zou die het vangnet in werking stellen en zou
 * een bewuste 404 als 500 bij de client aankomen. Keerzijde: een 5xx die als
 * `WebApplicationException` binnenkomt, bereikt dat vangnet dan óók niet — vandaar dat die tak hier
 * zelf logt. Een 500 zonder logregel is in een demo met honderd magazijnen niet te herleiden.
 */
@Provider
class ProblemExceptionMapper(private val context: MagazijnContext) : ExceptionMapper<WebApplicationException> {

    private val log = Logger.getLogger(ProblemExceptionMapper::class.java)

    override fun toResponse(exception: WebApplicationException): Response {
        val response = exception.response

        if (response.entity is Problem) return response

        val status = if (FrameworkfoutDetail.isOngeldigeParameter(exception)) {
            Response.Status.BAD_REQUEST.statusCode
        } else {
            response.status
        }

        val title = Response.Status.fromStatusCode(status)?.reasonPhrase ?: "Error"
        val foutId = UUID.randomUUID()

        // Een throw-site die de situatie kent geeft zijn eigen kenmerk mee; de rest krijgt de
        // terugval op de status.
        val foutcode = (exception as? SimulatorFout)?.foutcode ?: Foutcode.voorStatus(status)

        if (status >= SERVERFOUT_VANAF) {
            // De melding blijft uit de log: bij een exception van elders kan die gebruikersinvoer
            // dragen, en die van elke cause ook. Het correlatie-id koppelt log en antwoord aan elkaar.
            log.errorf(Foutspoor.van(exception), "Serverfout %d (foutId=%s, type=%s)", status, foutId, exception.javaClass.name)

            // Bij een 5xx gaat de melding niet naar de client: die kan interne details dragen, en er
            // is hier niets dat dat nog kan onderscheiden.
            return problemResponse(status = status, title = title, foutId = foutId, foutcode = foutcode)
        }

        // Ook een clientfout krijgt een regel, op INFO. Het antwoord draagt een correlatie-id, en een
        // id dat nergens in de log staat is geen correlatie maar een sierletter. De melding blijft
        // eruit om dezelfde reden als hierboven: die kan invoer dragen. Quarkus pakt een kapotte of
        // niet-passende body in als 400 met de Jackson-fout als cause; daarvan gaan type, veld en
        // positie mee. Foutcode en magazijn ook: zonder access-log is de OIN het enige dat een 404 en
        // een 401 bij hetzelfde magazijn met elkaar verbindt, en de OIN is publiek. Het beheerpad kiest
        // geen magazijn.
        val jsonFout = exception.cause as? JsonProcessingException

        log.infof(
            "Clientfout %d (foutId=%s, type=%s, oorzaak=%s, veld=%s, positie=%s, foutcode=%s, magazijn=%s)",
            status,
            foutId,
            exception.javaClass.name,
            exception.cause?.javaClass?.name ?: "geen",
            jsonFout?.let(::jsonVeld) ?: "geen",
            jsonFout?.let(::jsonPositie) ?: "onbekend",
            foutcode.code,
            context.magazijnOfNiets?.oin ?: "geen",
        )

        return problemResponse(
            status = status,
            title = title,
            detail = clientDetail(exception),
            foutId = foutId,
            foutcode = foutcode,
        )
    }

    /**
     * Het `detail` van een 4xx: bij een fout van het framework de vaste tekst van
     * [FrameworkfoutDetail], net als bij het echte magazijn; anders de veilige melding.
     */
    private fun clientDetail(exception: WebApplicationException): String? =
        FrameworkfoutDetail.voor(exception) ?: veiligDetail(exception.message)

    /**
     * Bij een 4xx is de melding juist nuttig — "Bericht X bestaat niet in magazijn Y" is precies wat
     * een aanroeper nodig heeft. Alleen niet als hij eruitziet als interne toestand: een stacktrace
     * of een bestandsverwijzing hoort nooit een client te bereiken, en aan een exception van elders
     * is niet te zien waar zijn melding vandaan komt.
     */
    private fun veiligDetail(melding: String?): String? {
        val opgeschoond = melding?.filter { it.code >= EERSTE_LEESBARE_TEKEN }?.trim()

        if (opgeschoond.isNullOrBlank()) return null

        if (FrameworkfoutDetail.isStandaardmelding(opgeschoond)) return null

        return if (INTERNE_SPOREN.containsMatchIn(opgeschoond)) null else opgeschoond
    }

    private companion object {
        const val SERVERFOUT_VANAF = 500

        /** Alles onder spatie is een controlteken; die horen niet in een antwoord. */
        const val EERSTE_LEESBARE_TEKEN = 0x20

        /** Stacktrace-achtige inhoud: een `at `-frame of een bron-verwijzing met regelnummer. */
        val INTERNE_SPOREN = Regex("""\bat [\w.$]+\(|\.(java|kt):\d+""")
    }
}
