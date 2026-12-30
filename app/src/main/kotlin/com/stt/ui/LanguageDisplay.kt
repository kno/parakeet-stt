package com.stt.ui

import com.stt.domain.Language

/**
 * English display names for the 25 supported [Language] values (task T5).
 * Lives in `:app` because the domain enum must stay untouched (T5
 * constraint); the model itself identifies languages by [Language.tag].
 */
object LanguageDisplay {
    fun displayName(language: Language): String =
        when (language) {
            Language.BULGARIAN -> "Bulgarian"
            Language.CROATIAN -> "Croatian"
            Language.CZECH -> "Czech"
            Language.DANISH -> "Danish"
            Language.DUTCH -> "Dutch"
            Language.ENGLISH -> "English"
            Language.ESTONIAN -> "Estonian"
            Language.FINNISH -> "Finnish"
            Language.FRENCH -> "French"
            Language.GERMAN -> "German"
            Language.GREEK -> "Greek"
            Language.HUNGARIAN -> "Hungarian"
            Language.ITALIAN -> "Italian"
            Language.LATVIAN -> "Latvian"
            Language.LITHUANIAN -> "Lithuanian"
            Language.MALTESE -> "Maltese"
            Language.POLISH -> "Polish"
            Language.PORTUGUESE -> "Portuguese"
            Language.ROMANIAN -> "Romanian"
            Language.SLOVAK -> "Slovak"
            Language.SLOVENIAN -> "Slovenian"
            Language.SPANISH -> "Español"
            Language.SWEDISH -> "Swedish"
            Language.RUSSIAN -> "Russian"
            Language.UKRAINIAN -> "Ukrainian"
        }
}
