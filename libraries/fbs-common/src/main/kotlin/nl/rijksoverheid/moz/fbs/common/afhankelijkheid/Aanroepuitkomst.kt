package nl.rijksoverheid.moz.fbs.common.afhankelijkheid

/** Aan wie een mislukte aanroep ligt: bepaalt wie het moet oplossen. */
enum class Kant(val label: String) {
    GEEN("geen"),

    /** De dienst die we aanroepen, of zijn kant van de FSC-koppeling. */
    DIENST("dienst"),

    /** Onze instellingen, certificaten, contracten of eigen outway. */
    KOPPELING("koppeling"),
}

/**
 * De uitkomst van één aanroep van een andere dienst. Een vaste lijst, zodat elke reeks vanaf de start op 0
 * kan staan en er geen willekeurige labelwaarde bij komt.
 */
enum class Aanroepuitkomst(val kant: Kant, val oorzaak: String) {
    GESLAAGD(Kant.GEEN, "geen"),

    DIENST_HTTP_FOUT(Kant.DIENST, "http_fout"),
    DIENST_TIMEOUT(Kant.DIENST, "timeout"),
    DIENST_NETWERKFOUT(Kant.DIENST, "netwerkfout"),
    DIENST_FSC_FOUT(Kant.DIENST, "fsc_fout"),
    DIENST_ONLEESBAAR(Kant.DIENST, "onleesbaar"),

    KOPPELING_HTTP_FOUT(Kant.KOPPELING, "http_fout"),
    KOPPELING_NETWERKFOUT(Kant.KOPPELING, "netwerkfout"),
    KOPPELING_TLS_FOUT(Kant.KOPPELING, "tls_fout"),
    KOPPELING_FSC_FOUT(Kant.KOPPELING, "fsc_fout"),
    KOPPELING_CONFIGURATIEFOUT(Kant.KOPPELING, "configuratiefout"),

    /** Een fout in onze eigen code, vóór of na de aanroep. */
    KOPPELING_ONVERWACHT(Kant.KOPPELING, "onverwacht"),
    ;

    companion object {

        /**
         * De uitkomst van een antwoord dat geen succes is.
         *
         * [fscFoutcode] is de header `Fsc-Error-Code`: volgens fsc-core zetten inway en outway die op elke
         * fout van henzelf. Zonder die header kwam het antwoord van de dienst. Een `3xx` of `4xx` van de dienst
         * betekent dat zij ons verzoek niet aanneemt (adres, toegang, contract), op "te druk" en "te traag" na.
         * Een `2xx` komt hier alleen als het antwoord niet te lezen was: zo meldt de REST-client dat.
         */
        fun vanStatus(status: Int, fscFoutcode: String?): Aanroepuitkomst = when {
            fscFoutcode in FSC_OVERKANT -> DIENST_FSC_FOUT
            fscFoutcode != null -> KOPPELING_FSC_FOUT
            status in GESLAAGDE_STATUS -> DIENST_ONLEESBAAR
            status in NIET_AANGENOMEN && status !in TIJDELIJK -> KOPPELING_HTTP_FOUT
            else -> DIENST_HTTP_FOUT
        }

        /** Via de eigen outway ([viaOutway]) is een mislukte verbinding die met de outway, niet met de dienst. */
        fun geenVerbinding(viaOutway: Boolean): Aanroepuitkomst =
            if (viaOutway) KOPPELING_NETWERKFOUT else DIENST_NETWERKFOUT

        /**
         * Codes die bij de overkant horen: de dienst of zijn inway is niet bereikbaar, heeft een onbruikbaar
         * adres, biedt de dienst niet aan of faalt in een eigen plugin. De eerste twee staan in fsc-core, de
         * andere komen van OpenFSC.
         *
         * Elke andere code telt bij de koppeling. Een paar daarvan kan ook van de overkant komen
         * (`SERVER_ERROR`, `TRANSACTION_LOG_WRITE_ERROR`, `ERROR_WHILE_AUTHORIZING_REQUEST`,
         * `UNABLE_TO_GET_TOKEN_FOR_GRANT_HASH`): de header zegt niet van wie.
         */
        private val FSC_OVERKANT = setOf(
            "ERROR_CODE_SERVICE_UNREACHABLE",
            "ERROR_CODE_SERVICE_NOT_FOUND",
            "COULD_NOT_SETUP_CONN_TO_INWAY",
            "ERROR_EXECUTING_PLUGIN_CHAIN",
        )

        private val GESLAAGDE_STATUS = 200..299

        private val NIET_AANGENOMEN = 300..499

        private val TIJDELIJK = setOf(408, 429)
    }
}
