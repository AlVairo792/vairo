package com.juli.mlcall

/** Semua angka yang mungkin berubah per patch ada di sini. CEK ULANG di game. */
object Config {
    // Wilayah timer game (fraksi layar landscape): kiri, atas, kanan, bawah
    const val TIMER_L = 0.44f
    const val TIMER_T = 0.00f
    const val TIMER_R = 0.56f
    const val TIMER_B = 0.07f

    // Jadwal objektif (detik game). Sesuaikan dengan patch terbaru.
    const val TURTLE_FIRST = 120
    const val TURTLE_RESPAWN = 180
    const val LORD_FIRST = 480
    const val LORD_RESPAWN = 240

    const val WARN_BEFORE = 20      // call sebelum spawn
    const val CALL_COOLDOWN_MS = 8000L
    const val SCAN_INTERVAL_MS = 1000L
    const val MAX_GAME_SECONDS = 60 * 40
}
