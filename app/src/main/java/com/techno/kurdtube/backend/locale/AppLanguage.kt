package com.techno.kurdtube.backend.locale

import com.techno.kurdtube.R

/**
 * Languages the app supports. The code is the BCP 47 language tag which is also
 * used as the folder qualifier of the translated resources (values-ckb, values-kmr).
 */
enum class AppLanguage(
    val code: String,
    val label: Int,
) {
    ENGLISH("en", R.string.language_english),
    KURDISH_SORANI("ckb", R.string.language_kurdish_sorani),
    KURDISH_KURMANJI("kmr", R.string.language_kurdish_kurmanji),
    ;

    companion object {
        val DEFAULT = ENGLISH

        fun fromCode(code: String?): AppLanguage = values().firstOrNull { it.code == code } ?: DEFAULT
    }
}
