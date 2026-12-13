package de.oejendorferdamm.core.update

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.oejendorferdamm.core.m3.M3Feld
import de.oejendorferdamm.core.m3.M3Gruppe
import de.oejendorferdamm.core.m3.M3Hinweis
import de.oejendorferdamm.core.m3.M3Knopf
import de.oejendorferdamm.core.m3.M3Schalter
import kotlinx.coroutines.launch
import java.io.File

/** Woher eine App ihre Updates holt (GitHub-Releases bzw. bei DammTable der verschlüsselte Kanal) */
interface UpdateQuelle {
    suspend fun suchen(): Result<GithubUpdate.Info>
    suspend fun laden(context: Context, info: GithubUpdate.Info, fortschritt: (Float) -> Unit = {}): File
}

/**
 * Seit Dezember 2026 holt der DammLauncher die Updates aller Damm-Apps – gesammelt und in ruhigen Minuten.
 * Die Apps selbst suchen nur noch, wenn man es ausdrücklich einschaltet.
 */
object LauncherUpdates {
    /** Einmal nach dem Update auf diese Version: das eigene automatische Update ausschalten (auch wenn es an war) */
    fun einmalAusschalten(context: Context, ausschalten: () -> Unit) {
        val p = context.getSharedPreferences("damm_core", Context.MODE_PRIVATE)
        if (p.getBoolean("auto_update_ueber_launcher", false)) return
        runCatching(ausschalten)
        p.edit().putBoolean("auto_update_ueber_launcher", true).apply()
    }

    const val HINWEIS = "Die Updates aller Damm-Apps holt der DammLauncher – einmal am Tag in einer ruhigen Minute, " +
        "gesammelt für alle Apps. Hier kannst du trotzdem von Hand nachsehen."
}

/**
 * Einheitlicher Update-Bereich aller Damm-Apps (Einstellungen → Updates): Hinweis auf den DammLauncher, installierte
 * Version, „Jetzt suchen“, neue Version mit Notizen und „Jetzt aktualisieren“, dazu der Schalter fürs eigene
 * automatische Suchen – beim Einschalten mit freundlicher Rückfrage. [bekannt]: schon gefundene neue Version (automatische Suche der App).
 */
@Composable
fun UpdateBereich(app: String, version: String, quelle: UpdateQuelle, autoUpdate: Boolean, onAutoUpdate: (Boolean) -> Unit, bekannt: GithubUpdate.Info? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember(bekannt) { mutableStateOf(bekannt) }
    var status by remember { mutableStateOf("") }
    var sucht by remember { mutableStateOf(false) }
    var laedt by remember { mutableStateOf(false) }
    var fortschritt by remember { mutableFloatStateOf(0f) }
    var rueckfrage by remember { mutableStateOf(false) }
    val f = MaterialTheme.colorScheme

    M3Gruppe {
        M3Feld {
            Text("Installiert: $version", color = f.onSurface, fontSize = 19.sp)
            Spacer(Modifier.height(8.dp))
            M3Hinweis(LauncherUpdates.HINWEIS)
            Spacer(Modifier.height(16.dp))
            M3Knopf(if (sucht) "Sucht …" else "Jetzt nach Updates suchen") {
                if (sucht || laedt) return@M3Knopf
                sucht = true; status = ""
                scope.launch {
                    quelle.suchen().onSuccess { i ->
                        if (Versionen.istNeuer(i.version, version)) info = i else { info = null; status = "Auf dem neuesten Stand." }
                    }.onFailure { status = "Suche nicht möglich: ${it.message}" }
                    sucht = false
                }
            }
            if (status.isNotEmpty()) { Spacer(Modifier.height(10.dp)); M3Hinweis(status) }
        }
        info?.let { i ->
            M3Feld {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(f.primaryContainer).padding(20.dp)) {
                    Text("Neue Version ${i.version}", color = f.onPrimaryContainer, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    if (i.notizen.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(i.notizen.trim(), color = f.onPrimaryContainer, fontSize = 15.sp, maxLines = 10)
                    }
                    Spacer(Modifier.height(12.dp))
                    M3Knopf(if (laedt) "Lädt … ${(fortschritt * 100).toInt()} %" else "Jetzt aktualisieren", Modifier.fillMaxWidth(), betont = true) {
                        if (laedt) return@M3Knopf
                        if (!GithubUpdate.darfInstallieren(context)) {
                            status = "Bitte $app einmal erlauben, Apps zu installieren – dann noch einmal tippen."
                            GithubUpdate.erlaubnisOeffnen(context)
                            return@M3Knopf
                        }
                        laedt = true; status = ""
                        scope.launch {
                            runCatching { quelle.laden(context, i) { fortschritt = it } }
                                .onSuccess { runCatching { GithubUpdate.installieren(context, it) }.onFailure { e -> status = "Installation nicht möglich: ${e.message}" } }
                                .onFailure { status = it.message ?: "Herunterladen fehlgeschlagen" }
                            laedt = false
                        }
                    }
                }
            }
        }
        M3Feld {
            M3Schalter("Selbst automatisch nach Updates suchen", autoUpdate,
                if (autoUpdate) "An – $app sucht zusätzlich zum DammLauncher selbst." else "Aus – der DammLauncher kümmert sich.") { an ->
                if (an) rueckfrage = true else onAutoUpdate(false)
            }
        }
    }

    if (rueckfrage) {
        AlertDialog(
            onDismissRequest = { rueckfrage = false },
            title = { Text("Lieber über den DammLauncher") },
            text = {
                Text("Normalerweise kümmert sich der DammLauncher um die Updates aller Damm-Apps – gesammelt, in ruhigen Minuten " +
                    "und ohne Fenster mitten im Unterricht.\n\nDu kannst es hier trotzdem einschalten, zum Beispiel auf einem Gerät ohne " +
                    "DammLauncher. Dann sucht $app zusätzlich selbst. Mach das bitte nur, wenn du weißt, was du tust. 🙂")
            },
            confirmButton = { TextButton({ rueckfrage = false; onAutoUpdate(true) }) { Text("Trotzdem einschalten") } },
            dismissButton = { TextButton({ rueckfrage = false }) { Text("Lieber nicht") } },
        )
    }
}
