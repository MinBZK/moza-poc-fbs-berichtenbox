package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtEntity
import nl.rijksoverheid.moz.fbs.kern.exception.DomainValidationException
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger
import java.time.Instant

/**
 * JPA-entity voor `publicatie_deliveries`. Internal: alleen de
 * adapter-laag binnen het `publicatie/`-package raakt deze klasse aan.
 *
 * `status` als string-enum opgeslagen: leesbaar in de DB en safe bij
 * toevoegen van nieuwe enum-waarden (ordinaal-opslag zou stiekem breken
 * bij herordening).
 *
 * Mutator-methoden ([markeerGeslaagd], [markeerMislukt]) bewaken de
 * state-machine met `check(...)` zodat een illegal state-overgang
 * (bijv. `MISLUKT → GEPUBLICEERD`) een exceptie geeft i.p.v. de DB-rij
 * stilletjes te overschrijven.
 */
@Entity
@Table(name = "publicatie_deliveries")
internal class PublicatieDeliveryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false)
    var id: Long = 0

    // FK op de surrogate PK `berichten.id` via `bericht_db_id`, conform de
    // child-tabel-conventie (zie CLAUDE.md). De business-key `berichtId` blijft
    // bereikbaar via deze relatie; LAZY zodat de claim-query niet onnodig het
    // hele bericht (incl. `inhoud`-TEXT) inleest.
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bericht_db_id", nullable = false)
    lateinit var bericht: BerichtEntity

    /**
     * Rauw opgeslagen als String i.p.v. via `AttributeConverter<Publicatiedoel,
     * String>`: Kotlin value classes worden door de JVM ge-erased naar hun
     * onderliggende type, waardoor Hibernate de converter een raw String
     * doorgeeft en de cast naar `Publicatiedoel` faalt met `ClassCastException`.
     * `toClaim()` en `nieuwe()` valideren rondom de boundary via
     * `Publicatiedoel(...)`; een corrupte rij wordt bij het lezen een [OnleesbareClaim].
     */
    @Column(nullable = false, length = 64)
    var doel: String = ""
        internal set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var status: DeliveryStatus = DeliveryStatus.TE_PUBLICEREN
        internal set

    @Column(nullable = false)
    var pogingen: Int = 0
        internal set

    @Column(name = "volgende_poging", nullable = false)
    var volgendePoging: Instant = Instant.EPOCH
        internal set

    @Column(name = "laatste_fout", columnDefinition = "TEXT")
    var laatsteFout: String? = null
        internal set

    /** `null` zonder mislukte poging, en voor rijen die mislukten voordat deze kolom bestond. */
    @Enumerated(EnumType.STRING)
    @Column(name = "laatste_oorzaak", length = 32)
    var laatsteOorzaak: Mislukoorzaak? = null
        internal set

    @Column(name = "laatste_http_status")
    var laatsteHttpStatus: Int? = null
        internal set

    @Column(name = "gepubliceerd_op")
    var gepubliceerdOp: Instant? = null
        internal set

    @Column(name = "aangemaakt_op", nullable = false)
    var aangemaaktOp: Instant = Instant.EPOCH

    fun toClaim(): GeclaimdeRij = try {
        PublicatieClaim(
            claimId = id,
            berichtId = bericht.berichtId,
            doel = Publicatiedoel(doel),
            pogingen = pogingen,
        )
    } catch (ex: DomainValidationException) {
        // Zonder de waarde: die is per definitie onverwacht.
        log.errorf(Foutspoor.van(ex), "Outbox-rij niet-conform: claimId=%d doel.length=%d pogingen=%d", id, doel.length, pogingen)

        OnleesbareClaim(id, bericht.berichtId)
    }

    /**
     * Markeer de delivery als succesvol afgeleverd. Status wordt terminal
     * `GEPUBLICEERD`; `gepubliceerdOp` wordt gezet, `laatsteFout` gewist.
     *
     * Fout bij illegal transition (bv. al `MISLUKT`): de claim-stream zou
     * dan door een race een al-gemarkeerde delivery opnieuw verwerken.
     */
    internal fun markeerGeslaagd(tijdstip: Instant) {
        check(status == DeliveryStatus.TE_PUBLICEREN) {
            "markeerGeslaagd: ongeldige status-overgang vanuit $status (claimId=$id)"
        }
        status = DeliveryStatus.GEPUBLICEERD
        gepubliceerdOp = tijdstip
        laatsteFout = null
        laatsteOorzaak = null
        laatsteHttpStatus = null
    }

    /**
     * Markeer de delivery na een mislukte poging.
     *
     * - [volgendePoging] != null: blijft `TE_PUBLICEREN`, `pogingen++`,
     *   `laatsteFout` opgeslagen, nieuwe `volgendePoging` gezet.
     * - [volgendePoging] == null: status wordt terminal `MISLUKT`.
     */
    internal fun markeerMislukt(fout: String, oorzaak: Mislukoorzaak, volgendePoging: Instant?, httpStatus: Int? = null) {
        check(status == DeliveryStatus.TE_PUBLICEREN) {
            "markeerMislukt: ongeldige status-overgang vanuit $status (claimId=$id)"
        }
        pogingen += 1
        laatsteFout = fout.take(MAX_FOUT_LENGTE)
        laatsteOorzaak = oorzaak
        laatsteHttpStatus = httpStatus

        if (volgendePoging == null) {
            status = DeliveryStatus.MISLUKT
        } else {
            this.volgendePoging = volgendePoging
        }
    }

    companion object {
        private val log = Logger.getLogger(PublicatieDeliveryEntity::class.java)

        // Defense-in-depth dubbel met [FoutBeschrijving.saneer]: die saneert
        // upstream tot 4 KiB; deze entity-grens vangt rauwe inserts (bv. via
        // toekomstige DB-import) op zodat een 1 MiB stack trace de rij niet
        // doet uitgroeien. Beide grenzen zelfde 4 KiB; pas in tandem aan.
        private const val MAX_FOUT_LENGTE = 4_096

        internal fun nieuwe(
            bericht: BerichtEntity,
            doel: Publicatiedoel,
            volgendePoging: Instant,
            aangemaaktOp: Instant,
        ): PublicatieDeliveryEntity = PublicatieDeliveryEntity().apply {
            this.bericht = bericht
            this.doel = doel.key
            this.status = DeliveryStatus.TE_PUBLICEREN
            this.pogingen = 0
            this.volgendePoging = volgendePoging
            this.aangemaaktOp = aangemaaktOp
        }
    }
}
