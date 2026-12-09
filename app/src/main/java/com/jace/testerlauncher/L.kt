package com.jace.testerlauncher

import java.util.Locale

/** 언어: 휴대폰 언어가 한국어면 한글, 그 외는 모두 영어 */
object L {
    val ko: Boolean
        get() = Locale.getDefault().language == "ko"
    val loc: Locale
        get() = if (ko) Locale.KOREA else Locale.ENGLISH
}

fun tr(ko: String, en: String): String = if (L.ko) ko else en
