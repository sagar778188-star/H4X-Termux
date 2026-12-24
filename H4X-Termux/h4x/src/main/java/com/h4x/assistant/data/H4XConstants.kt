package com.h4x.assistant.data

/**
 * Core app-wide constants for wake phrases, Gemini endpoints, and male/female voices.
 */
object H4XConstants {
    val WAKE_PHRASES: List<String> = listOf(
        "hey sara",
        "ok sara",
        "okay sara",
        "hi sara",
        "hello sara",
        "sara",
        "hey sarah",
        "ok sarah",
        "okay sarah",
        "hi sarah",
        "hello sarah",
        "sarah",
        "hey sahara",
        "ok sahara",
        "sahara"
    )

    const val GEMINI_MODEL = "models/gemini-3.1-flash-live-preview"
    const val GEMINI_REST_MODEL = "gemini-2.5-flash"
    const val GEMINI_REST_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
    const val GEMINI_WS_ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    const val DEFAULT_VOICE = "Kore"
    const val DEFAULT_MALE_VOICE = "Fenrir"
    val FEMALE_VOICES: Set<String> = setOf("Kore", "Aoede", "Leda", "Zephyr")
    val MALE_VOICES: Set<String> = setOf("Charon", "Fenrir", "Puck", "Orus")
    val ALL_VOICES: List<String> = listOf(
        "Aoede",
        "Kore",
        "Leda",
        "Zephyr",
        "Charon",
        "Fenrir",
        "Puck",
        "Orus"
    )

    fun isFemaleVoice(voiceName: String): Boolean {
        return FEMALE_VOICES.any { it.equals(voiceName.trim(), ignoreCase = true) }
    }

    fun voiceGenderLabel(voiceName: String): String {
        return if (isFemaleVoice(voiceName)) "female" else "male"
    }
}
