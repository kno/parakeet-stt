package com.stt.domain

/**
 * The 25 languages supported by the Parakeet TDT 0.6B v3 int8 model
 * (AGENTS.md §1; tags verified against the upstream Hugging Face repository
 * in spec log L4). [tag] is the model's language identifier, lowercase
 * ISO 639-1.
 */
enum class Language(
    val tag: String,
) {
    BULGARIAN("bg"),
    CROATIAN("hr"),
    CZECH("cs"),
    DANISH("da"),
    DUTCH("nl"),
    ENGLISH("en"),
    ESTONIAN("et"),
    FINNISH("fi"),
    FRENCH("fr"),
    GERMAN("de"),
    GREEK("el"),
    HUNGARIAN("hu"),
    ITALIAN("it"),
    LATVIAN("lv"),
    LITHUANIAN("lt"),
    MALTESE("mt"),
    POLISH("pl"),
    PORTUGUESE("pt"),
    ROMANIAN("ro"),
    SLOVAK("sk"),
    SLOVENIAN("sl"),
    SPANISH("es"),
    SWEDISH("sv"),
    RUSSIAN("ru"),
    UKRAINIAN("uk"),
    ;

    companion object {
        /**
         * Resolves a language by its model tag, case-insensitively.
         *
         * @return the matching [Language], or null when [tag] is not one of
         *   the 25 supported languages.
         */
        fun fromTag(tag: String): Language? = entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) }
    }
}
