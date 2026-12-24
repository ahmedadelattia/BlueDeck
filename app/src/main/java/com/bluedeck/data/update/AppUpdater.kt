package com.bluedeck.data.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.bluedeck.BuildConfig
import com.bluedeck.data.repository.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Updates the app from the releases of a GitHub repository the owner names, using a read-only token they
 * paste in. A release is tagged "v<versionCode>" and carries one .apk. Android itself refuses an APK that
 * isn't signed with the key of the installed app, so the repository can't swap in someone else's build.
 *
 * The token is sealed with the Keystore and sent only to api.github.com (OkHttp drops it when GitHub
 * redirects the download to its file host). Nothing here is logged.
 */
object AppUpdater {
    data class Release(val versionCode: Int, val name: String, val notes: String, val assetUrl: String, val size: Long)

    private const val FILE = "bluedeck_update"
    private const val CHECK_EVERY_MS = 6 * 60 * 60_000L
    /** Where releases come from unless the owner names another repository. Public, so no token is needed. */
    private const val DEFAULT_REPO = "ahmedadelattia/BlueDeck"

    /** What the installer last said, for the settings page. */
    val message = MutableStateFlow<String?>(null)

    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun repo(c: Context): String = prefs(c).getString("repo", "")?.ifBlank { null } ?: DEFAULT_REPO
    fun hasToken(c: Context): Boolean = !prefs(c).getString("token", "").isNullOrBlank()
    fun setRepo(c: Context, value: String) =
        prefs(c).edit().putString("repo", value.trim().removePrefix("https://github.com/").trim('/')).apply()
    fun setToken(c: Context, value: String) =
        prefs(c).edit().putString("token", if (value.isBlank()) "" else SecretBox.seal(value.trim())).apply()

    fun dueForCheck(c: Context) =
        repo(c).isNotBlank() && System.currentTimeMillis() - prefs(c).getLong("checked_at", 0L) > CHECK_EVERY_MS

    private fun request(c: Context, url: String, accept: String): Request {
        val token = SecretBox.open(prefs(c).getString("token", ""))
        return Request.Builder().url(url).header("Accept", accept)
            .apply { if (!token.isNullOrBlank()) header("Authorization", "Bearer $token") }
            .build()
    }

    /** The newest release, or null when this build is already current. Throws with a readable message. */
    suspend fun check(c: Context): Release? = withContext(Dispatchers.IO) {
        val repo = repo(c)
        if (!repo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) throw IOException("Enter the repository as owner/name")
        http.newCall(request(c, "https://api.github.com/repos/$repo/releases/latest", "application/vnd.github+json")).execute().use { r ->
            when {
                r.code == 401 -> throw IOException("GitHub rejected the token. Make a new one.")
                r.code == 404 -> throw IOException("No release found. Check the repository name and that the token can read it.")
                !r.isSuccessful -> throw IOException("GitHub answered ${r.code}. Try again later.")
            }
            val json = JSONObject(r.body?.string().orEmpty())
            prefs(c).edit().putLong("checked_at", System.currentTimeMillis()).apply()
            val code = json.optString("tag_name").removePrefix("v").toIntOrNull()
                ?: throw IOException("The latest release isn't tagged like v47")
            if (code <= BuildConfig.VERSION_CODE) return@withContext null
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") }
                ?: throw IOException("The latest release has no APK attached")
            Release(code, json.optString("name").ifBlank { "Version $code" }, json.optString("body"), apk.getString("url"), apk.optLong("size"))
        }
    }

    /** Downloads the APK (reporting 0..1) and hands it to Android's installer. */
    suspend fun downloadAndInstall(c: Context, release: Release, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val app = c.applicationContext
        val file = File(app.cacheDir, "update.apk")
        try {
            http.newCall(request(app, release.assetUrl, "application/octet-stream")).execute().use { r ->
                if (!r.isSuccessful) throw IOException("Download failed (${r.code})")
                val body = r.body ?: throw IOException("Download failed")
                val total = body.contentLength().takeIf { it > 0 } ?: release.size
                file.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    body.byteStream().use { input ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            if (total > 0) progress((done.toFloat() / total).coerceAtMost(1f))
                        }
                    }
                }
            }
            install(app, file)
        } finally {
            file.delete()
        }
    }

    private fun install(app: Context, file: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            // After the first update made this way, Android 12+ can apply the next ones without a prompt.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("bluedeck.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val callback = PendingIntent.getBroadcast(
                app, id, Intent(app, UpdateInstallReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            )
            message.value = "Installing. BlueDeck closes when it finishes; open it again."
            session.commit(callback.intentSender)
        }
    }
}
