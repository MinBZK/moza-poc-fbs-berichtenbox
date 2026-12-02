package nl.rijksoverheid.moz.fbs.appmanager

import io.quarkus.vertx.http.runtime.filters.Filters
import io.vertx.ext.web.RoutingContext
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes

/**
 * Eén `Referrer-Policy` per antwoord: `no-referrer`, behalve waar een resource [eigenOrigin] vraagt.
 * Het `session_token` staat in de URL van de eerste `/register_app`; zo geeft geen Referer hem door.
 *
 * Niet via `quarkus.http.header.*` plus een header in de resource: die voegen allebei toe. Ook "alleen
 * als de resource niets zette" werkt hier niet: in deze handler is de header van de resource nog niet
 * te zien, en hij kwam er daarna naast. Een resource vraagt zijn policy daarom hier aan, via de
 * routing-context.
 */
@ApplicationScoped
class ReferrerPolicyFilter {

    fun registreer(@Observes filters: Filters) {
        filters.register(
            { context ->
                context.addHeadersEndHandler {
                    context.response().headers().set(HEADER, context.get<String>(SLEUTEL) ?: NO_REFERRER)
                }

                context.next()
            },
            PRIORITEIT,
        )
    }

    companion object {
        private const val HEADER = "Referrer-Policy"
        private const val NO_REFERRER = "no-referrer"
        private const val SAME_ORIGIN = "same-origin"
        private val SLEUTEL = ReferrerPolicyFilter::class.java.name

        /** Vóór elk filter dat een antwoord kan afsluiten; Quarkus' hoogste eigen filter staat op 400. */
        private const val PRIORITEIT = 10_000

        /**
         * `same-origin` voor dit antwoord. Een formulier op een pagina onder `no-referrer` krijgt van de
         * browser `Origin: null`, en dan valt niet te zien dat het van de eigen origin komt.
         */
        fun eigenOrigin(context: RoutingContext) {
            context.put(SLEUTEL, SAME_ORIGIN)
        }
    }
}
