package nl.rijksoverheid.moz.fbs.testhulp

import java.text.MessageFormat
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * Vangt elke logregel op en geeft er alles van terug wat een log-backend kan uitschrijven: de
 * melding, de losse parameters en de stacktrace van `thrown`. De eigen code ([categorie]) staat
 * daarbij op het laagste niveau, zodat ook een debug-regel meetelt; de rest logt op zijn gewone
 * niveau, tenzij hij in [open] staat.
 *
 * De parameters apart, omdat een backend die anders formatteert dan deze test toch elke parameter
 * uitschrijft; een waarde die alleen in een parameter staat, staat dus ook in de log.
 *
 * De categorieën van Quarkus REST in [QUARKUS_REST_MET_INVOER] staan standaard níét open. De test-JVM
 * draait op de `LogManager` van de JDK, en daar past Quarkus zijn logconfiguratie niet toe; open
 * gezet zou de vanger een lek melden dat de klem in `application.properties` in een draaiende dienst
 * tegenhoudt. Juist dat maakt [open] bruikbaar als canary: wat er dan lekt, moet uit een geklemde
 * categorie komen.
 *
 * Vert.x en Netty loggen ook in de test-JVM via de JBoss-`LogManager`, buiten de JDK om. Wie die regels wil zien,
 * geeft met [logger] de loggers daarvan mee (`LogContext.getLogContext().getLogger(naam)`); daar geldt de
 * logconfiguratie van Quarkus wel.
 */
class Logvanger(
    categorie: String = "nl.rijksoverheid.moz",
    open: List<String> = emptyList(),
    logger: (String) -> Logger = Logger::getLogger,
) : AutoCloseable {

    private val root: Logger = logger("")
    private val opengezet: List<Logger> = (listOf(categorie) + open).map(logger)
    private val vorigeNiveaus: List<Level?> = opengezet.map { it.level }
    private val regels = mutableListOf<LogRecord>()

    private val handler = object : Handler() {
        override fun publish(record: LogRecord) {
            synchronized(regels) { regels.add(record) }
        }

        override fun flush() = Unit

        override fun close() = Unit
    }

    init {
        handler.level = Level.ALL
        opengezet.forEach { it.level = Level.ALL }
        root.addHandler(handler)
    }

    /**
     * Alles wat de opgevangen regels kunnen uitschrijven, als één tekst. Een regel met losse
     * parameters (`infov`) staat er ook opgemaakt in, zodat een test op de vorm van de regel kan
     * toetsen.
     */
    fun tekst(): String = opgevangen().joinToString("\n") { weergave(it) }

    /**
     * De categorieën die iets uit [fragmenten] uitschreven. De kant van de testclient
     * (`org.apache.http`) telt niet mee: die logt het eigen verzoek van de test.
     */
    fun bronnenVan(fragmenten: List<String>): Set<String> = opgevangen()
        .filterNot { it.loggerName.orEmpty().startsWith("org.apache.http") }
        .filter { regel -> weergave(regel).let { tekst -> fragmenten.any(tekst::contains) } }
        .map { it.loggerName.orEmpty() }
        .toSet()

    /** De opgevangen regels zelf, voor een toets op niveau of meegegeven exceptie. */
    fun regels(): List<LogRecord> = opgevangen()

    private fun opgevangen(): List<LogRecord> = synchronized(regels) { regels.toList() }

    private fun weergave(regel: LogRecord): String = listOfNotNull(
        regel.message,
        regel.parameters?.let { parameters -> runCatching { MessageFormat.format(regel.message, *parameters) }.getOrNull() },
        regel.parameters?.joinToString(" | ") { "$it" },
        regel.thrown?.stackTraceToString(),
    ).joinToString("\n")

    override fun close() {
        root.removeHandler(handler)
        opengezet.zip(vorigeNiveaus).forEach { (logger, niveau) -> logger.level = niveau }
    }
}

/**
 * [waarde] en elk stuk ervan van [MINIMALE_FRAGMENTLENGTE] tekens of meer, zoals het in een log kan
 * opduiken als een bibliotheek een deel van de invoer citeert.
 */
fun herkenbareDelen(waarde: String): List<String> =
    (MINIMALE_FRAGMENTLENGTE..waarde.length).flatMap { lengte -> waarde.windowed(lengte) }.distinct()

/** Vanaf zes tekens is een stuk van een identificatienummer herkenbaar en geen toeval meer. */
const val MINIMALE_FRAGMENTLENGTE = 6

/**
 * De categorieën van Quarkus REST die een onleesbare body of een niet te converteren parameter op
 * DEBUG of TRACE loggen met de exceptie zelf, en daarmee de invoer. Elke dienst die JSON met een
 * ontvanger aanneemt, zet ze vast op INFO, met `level` en `min-level`.
 */
val QUARKUS_REST_MET_INVOER = listOf(
    "org.jboss.resteasy.reactive.server.handlers.RequestDeserializeHandler",
    "org.jboss.resteasy.reactive.server.handlers.ParameterHandler",
    "org.jboss.resteasy.reactive.common.core.AbstractResteasyReactiveContext",
    "WebApplicationException",
)

/**
 * De categorieën waarin de REST-client verzoek en antwoord logt, op INFO; diensten met een client
 * zetten ze vast op WARN.
 */
val REST_CLIENT_LOGGING = listOf(
    "org.jboss.resteasy.reactive.client.logging",
    "org.jboss.resteasy.reactive.client.logging.DefaultClientLogger",
)

/**
 * De categorie waarin de REST-client op DEBUG een antwoord meldt dat geen JSON is, met de exceptie van Jackson, die
 * het antwoord citeert; diensten die er persoonsgegevens mee ophalen, zetten haar vast op INFO.
 */
val REST_CLIENT_MET_ANTWOORD = listOf(
    "io.quarkus.rest.client.reactive.jackson.runtime.serialisers.ClientJacksonMessageBodyReader",
)

/**
 * De categorie waarin Vert.x een fout op een connection meldt, op ERROR en met de melding van Netty, die bij ongeldige
 * HTTP citeert wat de andere kant stuurde. Diensten met een REST-client zetten haar uit (`OFF`, met `level` en
 * `min-level`): de aanroeper krijgt dezelfde fout en logt hem zonder melding.
 */
val VERTX_MET_ANTWOORD = listOf("io.vertx.core.net.impl.ConnectionBase")

/**
 * De categorieën van quarkus-oidc die melden dat een token de controle niet doorstaat. De eerste
 * citeert het token met al zijn claims (naam, e-mail) als melding van de exceptie; de tweede noemt
 * de reden, en gaat mee uit zodat die niet dubbel in de log staat. Een dienst met inloggen zet
 * ze uit (`OFF`, met `level` en `min-level`) en meldt de mislukking zelf zonder claims.
 */
val QUARKUS_OIDC_MET_TOKEN = listOf(
    "io.quarkus.oidc.runtime.CodeAuthenticationMechanism",
    "io.quarkus.oidc.runtime.OidcProvider",
)

/**
 * De categorieën van Hibernate en de PostgreSQL-driver die de waarden van een databaserij loggen: de
 * eerste bij elke flush de hele entiteit, zodra heel `org.hibernate` op DEBUG staat, de andere elke
 * parameter of kolom op TRACE. Een dienst die persoonsgegevens met Hibernate opslaat, zet ze vast op
 * INFO, met `level` en `min-level`.
 */
val DATABASE_MET_RIJEN = listOf(
    "org.hibernate.orm.core",
    "org.hibernate.orm.jdbc.bind",
    "org.hibernate.orm.jdbc.extract",
    "org.postgresql.core.v3.QueryExecutorImpl",
)

/** Wat een canary openzet: de root, zodat ook een categorie met een kale naam meetelt. */
val ALLES = listOf("")
