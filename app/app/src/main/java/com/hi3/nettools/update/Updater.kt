package com.hi3.nettools.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A newer build published to the update channel. */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String?,
    val notes: String?,
)

/**
 * In-app over-the-air updater. Reads a small JSON manifest from GitHub (the repo's
 * dist/version.json), and if it names a higher versionCode than the installed build,
 * downloads that APK, verifies its SHA-256, and hands it to the system installer.
 *
 * The downloaded APK must be signed with the same key as the installed app, or the
 * installer rejects it as a signature mismatch.
 */
class Updater(
    private val context: Context,
    private val manifestUrl: String,
) {
    private val client = OkHttpClient()

    /** Returns the available update, or null if the installed build is current. */
    suspend fun check(currentVersionCode: Int): UpdateInfo? = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(manifestUrl).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("manifest HTTP ${resp.code}")
            val body = resp.body?.string() ?: throw IOException("empty manifest")
            val o = JSONObject(body)
            val info = UpdateInfo(
                versionCode = o.getInt("versionCode"),
                versionName = o.getString("versionName"),
                apkUrl = o.getString("apk"),
                sha256 = o.optString("sha256").ifBlank { null },
                notes = o.optString("notes").ifBlank { null },
            )
            if (info.versionCode > currentVersionCode) info else null
        }
    }

    /** Downloads the APK to app storage, verifying the checksum if the manifest gives one. */
    suspend fun download(info: UpdateInfo, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "hi3-nettools-${info.versionCode}.apk")
        client.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("apk HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("empty apk body")
            val total = body.contentLength()
            body.byteStream().use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    var readTotal = 0L
                    var n: Int
                    while (input.read(buf).also { n = it } >= 0) {
                        output.write(buf, 0, n)
                        readTotal += n
                        if (total > 0) onProgress(((readTotal * 100) / total).toInt().coerceIn(0, 100))
                    }
                }
            }
        }
        info.sha256?.let { expected ->
            val actual = sha256(out)
            if (!actual.equals(expected, ignoreCase = true)) {
                out.delete()
                throw IOException("checksum mismatch (expected $expected, got $actual)")
            }
        }
        out
    }

    /** Launches the system package installer for the downloaded APK. */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(16 * 1024)
            var n: Int
            while (ins.read(buf).also { n = it } >= 0) md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
