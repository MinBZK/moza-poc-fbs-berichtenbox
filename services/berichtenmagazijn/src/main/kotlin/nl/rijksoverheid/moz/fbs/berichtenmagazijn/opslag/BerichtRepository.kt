package nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag

import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import io.quarkus.panache.common.Page
import io.quarkus.panache.common.Sort
import jakarta.enterprise.context.ApplicationScoped
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.retention.HardDeleteKandidaat
import nl.rijksoverheid.moz.fbs.kern.identificatie.Identificatienummer
import nl.rijksoverheid.moz.fbs.kern.identificatie.IdentificatienummerType
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import java.time.Instant
import java.util.UUID

/**
 * Panache-repository voor berichten. Externe code werkt uitsluitend met [Bericht]
 * domeinobjecten — [BerichtEntity] is een `internal` implementatiedetail.
 *
 * Het generieke type-parameter `Long` verwijst naar de surrogate primary key van
 * [BerichtEntity]; externe callers adresseren berichten echter via de
 * bedrijfs-identifier ([Bericht.berichtId]). De naam [findByBerichtId] onderscheidt
 * dit expliciet van Panache's `findById` (surrogate PK).
 *
 * Ophaal-queries filteren standaard verwijderde rijen weg (`verwijderdOp IS NULL`)
 * zodat soft-delete-semantiek consistent is.
 */
@ApplicationScoped
class BerichtRepository : PanacheRepositoryBase<BerichtEntity, Long> {

    /** Persisteert een gevalideerd domeinobject. De entity-mapping gebeurt hier. */
    fun save(bericht: Bericht) {
        persist(BerichtEntity.fromDomain(bericht))
    }

    /**
     * Haalt een actief bericht op via de business-key. Verwijderde berichten
     * (soft-delete) worden uitgesloten.
     */
    fun findByBerichtId(berichtId: UUID): Bericht? =
        find("berichtId = ?1 and verwijderdOp is null", berichtId)
            .firstResult()
            ?.toDomain()

    /**
     * Helper voor sibling-repositories die een FK op `berichten.id` zetten:
     * vertaalt de business-key naar de bijbehorende [BerichtEntity]. Filtert
     * NIET op soft-delete — child-rijen mogen na soft-delete nog steeds bestaan.
     */
    internal fun findEntityByBerichtId(berichtId: UUID): BerichtEntity? =
        find("berichtId", berichtId).firstResult()

    /**
     * Lichtgewicht variant van [findEntityByBerichtId] die alleen de surrogate
     * PK projecteert. Voor callers (bv. native `INSERT … ON CONFLICT`) die de
     * FK-waarde nodig hebben zonder de hele rij in de PersistenceContext te
     * willen laden.
     */
    internal fun findDbIdByBerichtId(berichtId: UUID): Long? =
        getEntityManager()
            .createQuery("SELECT b.id FROM BerichtEntity b WHERE b.berichtId = :id", Long::class.javaObjectType)
            .setParameter("id", berichtId)
            .resultList
            .firstOrNull()

    /**
     * Variant van [findByBerichtId] die ook soft-deleted berichten teruggeeft.
     * Bedoeld voor flows die idempotent moeten zijn over soft-delete heen, zoals
     * de DELETE-endpoint die de tweede aanroep door dezelfde ontvanger als 204
     * (geen verandering) moet beantwoorden.
     */
    fun findIncludingDeleted(berichtId: UUID): BerichtMetVerwijderdOp? =
        find("berichtId", berichtId).firstResult()?.let { entity ->
            BerichtMetVerwijderdOp(entity.toDomain(), entity.verwijderdOp)
        }

    /**
     * Paged lijst van actieve berichten voor een ontvanger, optioneel gefilterd
     * op afzender. Sortering: nieuwste bericht eerst — gebruikelijke UX in
     * berichtenbox-views.
     */
    fun lijstVoorOntvanger(
        ontvanger: Identificatienummer,
        afzender: String?,
        page: Int,
        pageSize: Int,
    ): PagedBerichten {
        // De database-id als tweede sleutel, en niet alleen het tijdstip. Twee aanleveringen binnen
        // dezelfde klok-tik krijgen hetzelfde tijdstip, en dan is de volgorde zonder tiebreaker aan
        // de database: bij paginering kan een bericht daardoor op twee pagina's staan of op geen.
        // De id loopt op met de aanlevering, dus aflopend is dezelfde bedoeling als "nieuwste eerst".
        val sort = Sort.by("tijdstipOntvangst", Sort.Direction.Descending)
            .and("id", Sort.Direction.Descending)
        val query = if (afzender == null) {
            find(
                "ontvangerType = ?1 and ontvangerWaarde = ?2 and verwijderdOp is null",
                sort,
                ontvanger.type,
                ontvanger.waarde,
            )
        } else {
            find(
                "ontvangerType = ?1 and ontvangerWaarde = ?2 and afzender = ?3 and verwijderdOp is null",
                sort,
                ontvanger.type,
                ontvanger.waarde,
                afzender,
            )
        }
        val totaal = query.count()
        // `project` beperkt de SELECT tot de kopkolommen. Zonder dat leest Hibernate ook de
        // `inhoud`-TEXT van elke rij op de pagina in — tot 1 MiB per bericht — terwijl het
        // lijstantwoord die tekst niet draagt.
        val items = query.project(BerichtKopProjectie::class.java)
            .page(Page.of(page, pageSize))
            .list()
            .map { it.toDomain() }

        return PagedBerichten(
            berichten = items,
            page = page,
            pageSize = pageSize,
            totalElements = totaal,
        )
    }

    /**
     * Claimt een batch soft-deleted berichten die aan beide retentie-drempels
     * voldoen. Native query met `FOR UPDATE SKIP LOCKED` zodat parallelle pods
     * disjuncte rij-sets claimen. Caller MOET claim+delete binnen één
     * top-level transactie houden (rijen blijven gelockt totdat die commit).
     */
    fun claimVoorHardDelete(
        receiptDeadline: Instant,
        softDeleteDeadline: Instant,
        batchSize: Int,
    ): List<HardDeleteKandidaat> {
        @Suppress("UNCHECKED_CAST")
        val rijen = getEntityManager()
            .createNativeQuery(
                """
                SELECT id, bericht_id, ontvanger_type, ontvanger_waarde,
                       tijdstip_ontvangst, verwijderd_op
                FROM berichten
                WHERE verwijderd_op IS NOT NULL
                  AND verwijderd_op      <= :softDeadline
                  AND tijdstip_ontvangst <= :receiptDeadline
                ORDER BY verwijderd_op ASC
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
                """.trimIndent(),
            )
            .setParameter("softDeadline", softDeleteDeadline)
            .setParameter("receiptDeadline", receiptDeadline)
            .setParameter("batchSize", batchSize)
            .resultList as List<Array<Any?>>

        return rijen.map { row ->
            HardDeleteKandidaat(
                id = (row[0] as Number).toLong(),
                berichtId = row[1] as java.util.UUID,
                ontvangerType = row[2] as String,
                ontvangerWaarde = row[3] as String,
                // tijdstip_ontvangst is TIMESTAMPTZ (V5 trok de V1-kolom gelijk) → pgjdbc
                // geeft een Instant terug. verwijderd_op is nog TIMESTAMP WITHOUT TIME ZONE
                // (V2) → pgjdbc geeft LocalDateTime; Hibernate slaat Instant op als UTC, dus
                // terugconverteren met ZoneOffset.UTC houdt de round-trip stabiel.
                tijdstipOntvangst = row[4] as java.time.Instant,
                verwijderdOp = (row[5] as java.time.LocalDateTime).toInstant(java.time.ZoneOffset.UTC),
            )
        }
    }

    /** Hoeveel berichten aan beide drempels van [claimVoorHardDelete] voldoen, zonder ze te claimen. */
    fun telKandidatenVoorHardDelete(receiptDeadline: Instant, softDeleteDeadline: Instant): Long =
        (
            getEntityManager()
                .createNativeQuery(
                    """
                    SELECT COUNT(*)
                    FROM berichten
                    WHERE verwijderd_op IS NOT NULL
                      AND verwijderd_op      <= :softDeadline
                      AND tijdstip_ontvangst <= :receiptDeadline
                    """.trimIndent(),
                )
                .setParameter("softDeadline", softDeleteDeadline)
                .setParameter("receiptDeadline", receiptDeadline)
                .singleResult as Number
            ).toLong()

    /**
     * Hoe lang, in seconden, het oudste bericht dat aan beide drempels voldoet al gewist had moeten
     * zijn; 0 als er geen is. Het moment waarop een bericht wisbaar werd, is het latere van
     * `verwijderd_op + minSoftDeleteLeeftijd` en `tijdstip_ontvangst + minLeeftijd`. Met de klok van
     * de database, en `verwijderd_op` als UTC gelezen, zoals Hibernate het schrijft.
     */
    fun oudsteAchterstandVoorHardDelete(
        receiptDeadline: Instant,
        softDeleteDeadline: Instant,
        minLeeftijd: java.time.Period,
        minSoftDeleteLeeftijd: java.time.Period,
    ): Long =
        (
            getEntityManager()
                .createNativeQuery(
                    """
                    SELECT COALESCE(GREATEST(0, EXTRACT(EPOCH FROM now() - MIN(GREATEST(
                               (verwijderd_op AT TIME ZONE 'UTC')
                                   + make_interval(years => :softJaren, months => :softMaanden, days => :softDagen),
                               tijdstip_ontvangst
                                   + make_interval(years => :jaren, months => :maanden, days => :dagen))))), 0)
                    FROM berichten
                    WHERE verwijderd_op IS NOT NULL
                      AND verwijderd_op      <= :softDeadline
                      AND tijdstip_ontvangst <= :receiptDeadline
                    """.trimIndent(),
                )
                .setParameter("softDeadline", softDeleteDeadline)
                .setParameter("receiptDeadline", receiptDeadline)
                .setParameter("softJaren", minSoftDeleteLeeftijd.years)
                .setParameter("softMaanden", minSoftDeleteLeeftijd.months)
                .setParameter("softDagen", minSoftDeleteLeeftijd.days)
                .setParameter("jaren", minLeeftijd.years)
                .setParameter("maanden", minLeeftijd.months)
                .setParameter("dagen", minLeeftijd.days)
                .singleResult as Number
            ).toLong()

    /** `true` als de rij weg is. Wacht op een transactie die haar nog vasthoudt, zoals een commit die nog loopt. */
    fun isGewist(berichtDbId: Long): Boolean =
        getEntityManager()
            .createNativeQuery("SELECT id FROM berichten WHERE id = :id FOR UPDATE")
            .setParameter("id", berichtDbId)
            .resultList
            .isEmpty()

    /**
     * Hard-delete van de bericht-rij op de surrogate PK. Caller MOET eerst de
     * child-rijen (bijlagen, status) verwijderen — FK is RESTRICT.
     */
    fun hardDeleteByDbId(berichtDbId: Long): Int =
        delete("id = ?1", berichtDbId).toInt()

    /**
     * Markeert een bericht als verwijderd voor de opgegeven ontvanger.
     * Soft-delete: zet `verwijderdOp` op het huidige tijdstip. Retourneert
     * `true` als precies één rij is bijgewerkt; `false` als het bericht niet
     * bestond of niet bij de ontvanger hoorde of al verwijderd was.
     *
     * Werpt [IllegalStateException] als meer dan één rij is bijgewerkt — de
     * `(berichtId, ontvanger)`-combinatie is uniek voor actieve berichten,
     * dus dat duidt op datacorruptie en mag niet stil falen.
     */
    fun softDelete(berichtId: UUID, ontvanger: Identificatienummer, tijdstip: Instant): Boolean {
        val rows = update(
            "verwijderdOp = ?1 where berichtId = ?2 and ontvangerType = ?3 and ontvangerWaarde = ?4 and verwijderdOp is null",
            tijdstip,
            berichtId,
            ontvanger.type,
            ontvanger.waarde,
        )
        check(rows <= 1) {
            "softDelete heeft $rows rijen gewijzigd voor berichtId=$berichtId — verwacht 0 of 1 (mogelijke datacorruptie)"
        }
        return rows == 1
    }
}

/**
 * Resultaat van [BerichtRepository.findIncludingDeleted]. Maakt het mogelijk om
 * voor idempotente flows onderscheid te maken tussen "bestaat niet", "bestaat
 * maar verwijderd" en "actief".
 */
data class BerichtMetVerwijderdOp(
    val bericht: Bericht,
    val verwijderdOp: Instant?,
) {
    val isVerwijderd: Boolean get() = verwijderdOp != null
}

/**
 * Resultaat van een gepagineerde berichten-query. Bevat alleen de data die de
 * service nodig heeft; de Resource bouwt hierop HAL-pagina-links op.
 */
data class PagedBerichten(
    val berichten: List<BerichtKop>,
    val page: Int,
    val pageSize: Int,
    val totalElements: Long,
) {
    init {
        require(page >= 0) { "page mag niet negatief zijn (kreeg $page)" }
        require(pageSize > 0) { "pageSize moet > 0 zijn (kreeg $pageSize)" }
        require(totalElements >= 0) { "totalElements mag niet negatief zijn (kreeg $totalElements)" }
    }

    val totalPages: Int = ((totalElements + pageSize - 1) / pageSize).toInt()
}

/**
 * Vlakke vorm van de kopkolommen zoals Hibernate ze projecteert: losse velden, want een
 * JPQL-projectie kan de value classes van het domein niet zelf construeren. De veldnamen
 * moeten die van [BerichtEntity] volgen — Panache bindt de projectie op naam.
 *
 * [toDomain] loopt via [uitDbRij], zodat een niet-conforme rij op het lijstpad dezelfde
 * serverfout geeft als op het detailpad in plaats van een misleidende 400.
 */
internal data class BerichtKopProjectie(
    val berichtId: UUID,
    val afzender: String,
    val ontvangerType: IdentificatienummerType,
    val ontvangerWaarde: String,
    val onderwerp: String,
    val tijdstipOntvangst: Instant,
    val publicatietijdstip: Instant,
) {
    fun toDomain(): BerichtKop = uitDbRij(
        berichtId,
        diagnose = {
            "afzender.length=${afzender.length} ontvangerType=$ontvangerType " +
                "ontvangerWaarde.length=${ontvangerWaarde.length}"
        },
    ) {
        BerichtKop(
            berichtId = berichtId,
            afzender = Oin(afzender),
            ontvanger = Identificatienummer.of(ontvangerType, ontvangerWaarde),
            onderwerp = onderwerp,
            tijdstipOntvangst = tijdstipOntvangst,
            publicatietijdstip = publicatietijdstip,
        )
    }
}
