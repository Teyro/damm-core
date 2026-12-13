package de.oejendorferdamm.core.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Gemeinsamer Update-Weg der öffentlichen Damm-Apps: nur aus den GitHub-Releases von `Teyro/<repo>`, nur APKs mit
 * derselben Signatur wie die installierte App, Weiterleitungen nur zu GitHub. Ist GitHub nicht erreichbar, passiert nichts.
 * Liegt in src-compose, weil es androidx (FileProvider) und Coroutines braucht – der DammLauncher (ohne Abhängigkeiten)
 * hat seinen eigenen Weg mit 7-Tage-Sperre.
 *
 * Die App braucht einen FileProvider mit der Authority `<paket>.fileprovider`, der `cache/update/` freigibt.
 */
class GithubUpdate(repo: String, private val name: String = repo, private val maxBytes: Long = 150L * 1024 * 1024) : UpdateQuelle {
    private val api = "https://api.github.com/repos/Teyro/$repo/releases/latest"
    private val download = "https://github.com/Teyro/$repo/releases/download/"

    data class Info(val version: String, val url: String, val groesse: Long, val notizen: String)

    enum class Pruefung {
        IN_ORDNUNG,
        /** anders signiert (sehr alte Testversion auf dem Gerät): einmal deinstallieren und neu installieren */
        ANDERE_SIGNATUR,
        /** keine gültige Installationsdatei dieser App */
        UNGUELTIG,
    }

    fun istNeuer(neu: String, alt: String): Boolean = Versionen.istNeuer(neu, alt)

    /** Neuestes Release mit APK-Anhang; null, wenn nichts da oder GitHub nicht erreichbar */
    suspend fun pruefen(): Info? = withContext(Dispatchers.IO) { runCatching { abrufen() }.getOrNull() }

    /** Wie [pruefen], aber mit Fehler (für „Jetzt suchen“ mit Meldung) */
    override suspend fun suchen(): Result<Info> = abrufenMitFehler()

    suspend fun abrufenMitFehler(): Result<Info> = withContext(Dispatchers.IO) { runCatching { abrufen() ?: throw IOException("Release ohne APK-Anhang gefunden") } }

    private fun abrufen(): Info? {
        val c = URL(api).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", name)
        try {
            if (c.responseCode != 200) throw IOException("GitHub antwortete mit HTTP ${c.responseCode}")
            // die Release-Info ist klein – eine riesige Antwort wird gar nicht erst eingelesen
            val roh = c.inputStream.use { ein -> val b = ein.readNBytesBis(MAX_INFO + 1); if (b.size > MAX_INFO) throw IOException("Antwort zu groß"); b }
            val o = JSONObject(roh.toString(Charsets.UTF_8))
            val version = o.optString("tag_name").removePrefix("v")
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val url = a.optString("browser_download_url")
                if (a.optString("name").endsWith(".apk", ignoreCase = true) && url.startsWith(download) && version.isNotBlank()) {
                    return Info(version, url, a.optLong("size"), o.optString("body"))
                }
            }
            return null
        } finally {
            c.disconnect()
        }
    }

    /** Lädt die APK nach `cache/update/<name>.apk` und prüft die Signatur; wirft bei jedem Fehler (Datei wird dann gelöscht) */
    override suspend fun laden(context: Context, info: Info, fortschritt: (Float) -> Unit): File {
        val ziel = herunterladen(info.url, File(File(context.cacheDir, "update").apply { mkdirs() }, "$name.apk"), info.groesse, fortschritt)
        return when (pruefe(context, ziel)) {
            Pruefung.IN_ORDNUNG -> ziel
            Pruefung.ANDERE_SIGNATUR -> { ziel.delete(); throw IOException("Die neue Version ist anders signiert – $name bitte einmal deinstallieren und neu installieren.") }
            Pruefung.UNGUELTIG -> { ziel.delete(); throw IOException("Die geladene Datei ist keine gültige $name-Installationsdatei.") }
        }
    }

    /** Nur herunterladen (ohne Signaturprüfung) – nur von GitHub, Weiterleitungen nur zu GitHub, mit Größenprüfung */
    suspend fun herunterladen(adresse: String, ziel: File, groesse: Long = 0L, fortschritt: (Float) -> Unit = {}): File = withContext(Dispatchers.IO) {
        if (!adresse.startsWith(download)) throw IOException("Unerwartete Download-Adresse")
        var url = URL(adresse)
        var sprung = 0
        while (true) {
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", name)
            val code = c.responseCode
            if (code in 300..399) {
                val weiter = URL(url, c.getHeaderField("Location") ?: throw IOException("Weiterleitung ohne Ziel"))
                c.disconnect()
                if (weiter.protocol != "https" || !(weiter.host == "github.com" || weiter.host.endsWith(".githubusercontent.com"))) throw IOException("Unerwartete Weiterleitung")
                if (++sprung > 5) throw IOException("Zu viele Weiterleitungen")
                url = weiter
                continue
            }
            if (code != 200) { c.disconnect(); throw IOException("Herunterladen fehlgeschlagen (HTTP $code)") }
            try {
                var gelesen = 0L
                c.inputStream.use { ein ->
                    ziel.outputStream().use { aus ->
                        val puffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = ein.read(puffer)
                            if (n < 0) break
                            aus.write(puffer, 0, n)
                            gelesen += n
                            if (gelesen > maxBytes) throw IOException("Datei ist unerwartet groß")
                            if (groesse > 0) fortschritt((gelesen.toFloat() / groesse).coerceIn(0f, 1f))
                        }
                    }
                }
                if (groesse > 0 && gelesen != groesse) throw IOException("Download unvollständig ($gelesen von $groesse Bytes)")
            } catch (e: Exception) {
                ziel.delete()
                throw e
            } finally {
                c.disconnect()
            }
            break
        }
        ziel
    }

    companion object {
        private const val MAX_INFO = 2 * 1024 * 1024

        /** wie InputStream.readNBytes (erst ab Android 13) */
        private fun java.io.InputStream.readNBytesBis(max: Int): ByteArray {
            val aus = java.io.ByteArrayOutputStream()
            val puffer = ByteArray(16 * 1024)
            while (aus.size() < max) { val n = read(puffer, 0, minOf(puffer.size, max - aus.size())); if (n < 0) break; aus.write(puffer, 0, n) }
            return aus.toByteArray()
        }

        /**
         * Richtiges Paket und dieselbe Signatur wie die installierte App (SHA-256 der Zertifikate).
         * Lässt sich eine Signatur auf einem (alten) Board nicht auslesen, entscheidet der System-Installer –
         * der lehnt eine fremde Signatur ohnehin ab. So blockiert die Prüfung nie ein echtes Update.
         */
        @Suppress("DEPRECATION")
        fun pruefe(context: Context, apk: File): Pruefung = try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val neu = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            val alt = pm.getPackageInfo(context.packageName, flags)
            val a = abdruecke(alt)
            val n = neu?.let { abdruecke(it) } ?: emptySet()
            when {
                neu == null || neu.packageName != context.packageName -> Pruefung.UNGUELTIG
                a.isEmpty() || n.isEmpty() || a == n -> Pruefung.IN_ORDNUNG
                else -> Pruefung.ANDERE_SIGNATUR
            }
        } catch (_: Exception) {
            Pruefung.IN_ORDNUNG
        }

        @Suppress("DEPRECATION")
        private fun abdruecke(p: PackageInfo): Set<String> {
            val sig = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures
            return sig.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
        }

        fun darfInstallieren(context: Context) = context.packageManager.canRequestPackageInstalls()

        fun erlaubnisOeffnen(context: Context) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        fun installationsIntent(context: Context, apk: File): Intent {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
            return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun installieren(context: Context, apk: File) = context.startActivity(installationsIntent(context, apk))
    }
}
