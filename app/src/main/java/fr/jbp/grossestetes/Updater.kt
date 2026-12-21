package fr.jbp.grossestetes

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Bouton « Nouvelle version » : regarde sur GitHub s'il existe une version plus récente,
 * la télécharge et lance l'installation (par-dessus l'actuelle, données conservées).
 *
 * Les versions publiées par GitHub ont un nom de la forme « vc6-b12 » : 6 = numéro de version.
 */
object Updater {
    private const val LATEST =
        "https://api.github.com/repos/jbox0000-ux/grosses-tetes/releases/latest"

    fun installedCode(ctx: Context): Int = try {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else @Suppress("DEPRECATION") info.versionCode
    } catch (e: Exception) {
        0
    }

    /** Nom de la version installée, par exemple « 0.7 ». */
    fun installedName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    enum class Result { UPDATE, UP_TO_DATE, ERROR }

    /**
     * À appeler hors du fil principal. Mémorise la version disponible, s'il y en a une plus récente,
     * et dit ce qui s'est passé : nouvelle version, déjà à jour, ou vérification impossible.
     */
    fun check(ctx: Context): Result {
        val store = Store(ctx)
        try {
            val conn = Http.open(LATEST)
            val json = try {
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
            val o = JSONObject(json)
            val code = Regex("vc(\\d+)").find(o.optString("tag_name"))?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val assets = o.optJSONArray("assets")
            var url = ""
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) url = a.optString("browser_download_url")
                }
            }
            val name = Regex("\\d+(\\.\\d+)+").find(o.optString("name"))?.value ?: code.toString()
            store.updateCheckedAt = System.currentTimeMillis()
            if (code > installedCode(ctx) && url.isNotEmpty()) {
                if (store.updateCode != code) store.log("Nouvelle version disponible : $name")
                store.updateUrl = url
                store.updateName = name
                store.updateCode = code
                return Result.UPDATE
            }
            store.updateCode = 0
            return Result.UP_TO_DATE
        } catch (e: Exception) {
            // pas de réseau, GitHub indisponible… on réessaiera plus tard
            return Result.ERROR
        }
    }

    /** L'appli a-t-elle le droit d'installer ? Sinon, ouvre le réglage Android correspondant. */
    fun ensurePermission(activity: Activity): Boolean {
        if (activity.packageManager.canRequestPackageInstalls()) return true
        activity.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
        )
        return false
    }

    /** À appeler hors du fil principal : télécharge l'APK, renvoie le fichier. */
    fun download(ctx: Context, url: String, onProgress: (Int) -> Unit): File {
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
        val apk = File(dir, "GrossesTetes.apk")
        apk.delete()
        val conn = Http.open(url)
        try {
            val total = conn.contentLengthLong
            var done = 0L
            conn.inputStream.use { input ->
                FileOutputStream(apk).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done * 100 / total).toInt())
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        return apk
    }

    /** Ouvre l'écran d'installation d'Android (« Mettre à jour »). */
    fun install(activity: Activity, apk: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        activity.startActivity(intent)
    }
}
