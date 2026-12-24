package nl.rijksoverheid.moz.fbs.common.fsc

/**
 * De header waarmee inway en outway een fout van henzelf aankondigen (fsc-core, "Error Handling"). Staat hij op
 * een antwoord, dan heeft de dienst erachter het verzoek niet beantwoord.
 */
object FscFoutcode {

    const val HEADER = "Fsc-Error-Code"

    /** Vervangt een code met een andere vorm: de waarde komt van buiten en gaat de log in. */
    const val ONLEESBAAR = "ONLEESBARE_FSC_FOUTCODE"

    /** Zonder cijfers: geen enkele code heeft ze, en een identificatienummer kan er zo niet in meeliften. */
    private val VORM = Regex("[A-Z][A-Z_]{0,79}")

    fun van(headerwaarde: String?): String? {
        val code = headerwaarde?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        return if (VORM.matches(code)) code else ONLEESBAAR
    }
}
