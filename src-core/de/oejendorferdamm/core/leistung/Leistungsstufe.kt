package de.oejendorferdamm.core.leistung

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * Gemeinsame Leistungsstufe aller Damm-Apps: „sparsam“ für die alten CTOUCH-Panels (Android 8, schwache GPU),
 * „voll“ für die neuen Clevertouch-Einschübe. Jede App bietet dazu Automatisch / Voll / Spar in den Einstellungen;
 * die Automatik entscheidet überall gleich:
 * - Android 9 oder älter (vor Android 10 = alle alten CTOUCH-Boards), oder
 * - Android meldet das Gerät als „wenig Speicher“ (isLowRamDevice), oder
 * - weniger als 2,5 GB Arbeitsspeicher.
 */
object Leistungsstufe {
    const val AUTO = "auto"
    const val VOLL = "voll"
    const val SPAR = "spar"

    @Volatile private var ramMb = 0L
    @Volatile private var wenigSpeicher = false

    /** Einmal beim Start aufrufen (ohne Aufruf zählt nur die Android-Version) */
    fun init(context: Context) {
        if (ramMb > 0) return
        try {
            val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            ramMb = info.totalMem / (1024 * 1024)
            wenigSpeicher = am.isLowRamDevice
        } catch (_: Exception) {
        }
    }

    val automatischSparsam: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || wenigSpeicher || (ramMb in 1 until 2560)

    fun sparsam(modus: String): Boolean = when (modus) {
        VOLL -> false
        SPAR -> true
        else -> automatischSparsam
    }

    /** Für die Einstellungen: warum die Automatik so entscheidet */
    fun grund(): String = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> "sparsam (Android ${Build.VERSION.RELEASE} – älter als Android 10)"
        wenigSpeicher -> "sparsam (Android meldet wenig Speicher)"
        ramMb in 1 until 2560 -> "sparsam (nur ${ramMb / 1024.0} GB Arbeitsspeicher)".replace(".", ",")
        else -> "volle Leistung (Android ${Build.VERSION.RELEASE}" + (if (ramMb > 0) ", ${(ramMb + 512) / 1024} GB" else "") + ")"
    }
}
