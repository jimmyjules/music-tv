package dev.musictv.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import dev.musictv.AppGraph
import dev.musictv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/** A release found on GitHub. */
data class UpdateInfo(
    val version: String,
    val tag: String,
    val downloadUrl: String,
    val sizeBytes: Long?,
    val notes: String,
    val htmlUrl: String,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    /** [progress] in 0..1, or null when the size is unknown. */
    data class Downloading(val info: UpdateInfo, val progress: Float?) : UpdateState
    data class ReadyToInstall(val info: UpdateInfo, val apk: File) : UpdateState
    data class Failed(val reason: Reason, val detail: String? = null) : UpdateState

    enum class Reason { NETWORK, NOT_FOUND, NO_APK, INSTALL }
}

/**
 * In-app updater similar to SmartTube's: looks at the latest GitHub release of
 * [REPO], downloads the `music-tv.apk` asset and hands it to the system package installer.
 *
 * Use [UpdateChecker.get] – one instance per process, state survives screen changes.
 */
class UpdateChecker private constructor(
    private val context: Context,
    private val okHttp: OkHttpClient,
) {
    private val scope = AppGraph.get(context).appScope
    private val prefs = context.getSharedPreferences("updater", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var job: Job? = null

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /** True when the last automatic check is older than [intervalMs]. */
    fun isAutoCheckDue(intervalMs: Long = DAY_MS): Boolean =
        System.currentTimeMillis() - prefs.getLong(KEY_LAST_CHECK, 0L) >= intervalMs

    /** Version the user dismissed with "Later" today – the startup dialog does not show it again until the next check. */
    fun dismiss(info: UpdateInfo) {
        prefs.edit().putString(KEY_DISMISSED, info.version).apply()
        if (_state.value is UpdateState.Available) _state.value = UpdateState.Idle
    }

    fun wasDismissed(info: UpdateInfo): Boolean = prefs.getString(KEY_DISMISSED, null) == info.version

    /** Checks GitHub for a newer release. Runs in the background; observe [state]. */
    fun check(auto: Boolean = false) {
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = UpdateState.Checking
            val result = runCatching { fetchLatest() }
            if (auto) prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).remove(KEY_DISMISSED).apply()
            _state.value = result.fold(
                onSuccess = { info ->
                    when {
                        info == null -> UpdateState.Failed(UpdateState.Reason.NO_APK)
                        SemVer.isNewer(info.version, currentVersion) -> UpdateState.Available(info)
                        else -> {
                            // The APK of an update that is installed by now is ~10 MB of dead weight in the cache.
                            withContext(Dispatchers.IO) { File(context.cacheDir, UPDATE_DIR).deleteRecursively() }
                            UpdateState.UpToDate
                        }
                    }
                },
                onFailure = { e ->
                    if (e is NotFound) UpdateState.Failed(UpdateState.Reason.NOT_FOUND)
                    else UpdateState.Failed(UpdateState.Reason.NETWORK, e.message)
                },
            )
        }
    }

    /** Downloads the APK of [info] (with progress) and then moves to [UpdateState.ReadyToInstall]. */
    fun download(info: UpdateInfo) {
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = UpdateState.Downloading(info, if (info.sizeBytes != null) 0f else null)
            _state.value = runCatching { downloadApk(info) }.fold(
                onSuccess = { UpdateState.ReadyToInstall(info, it) },
                onFailure = { UpdateState.Failed(UpdateState.Reason.NETWORK, it.message) },
            )
        }
    }

    /** Whether Android lets this app launch the package installer ("install unknown apps"). */
    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /**
     * Opens the "install unknown apps" setting for this app. On Fire TV this lives under
     * Settings → My Fire TV → Developer options → Install unknown apps; if the direct screen
     * does not exist there, fall back to the general security / developer settings.
     */
    fun openUnknownSourcesSettings() {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                add(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            }
            add(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            add(Intent(Settings.ACTION_SECURITY_SETTINGS))
            add(Intent(Settings.ACTION_SETTINGS))
        }
        for (intent in candidates) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
    }

    /** Launches the system installer for a downloaded APK. Returns false if no installer could be started. */
    fun install(apk: File): Boolean {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}$AUTHORITY_SUFFIX", apk)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        @Suppress("DEPRECATION")
        val intents = listOf(
            Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri)
                .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                .putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, context.packageName),
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_MIME),
        )
        for (intent in intents) {
            try {
                context.startActivity(intent.addFlags(flags))
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        _state.value = UpdateState.Failed(UpdateState.Reason.INSTALL)
        return false
    }

    private class NotFound : IOException("release not found")

    private suspend fun fetchLatest(): UpdateInfo? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "music-tv-updater")
            .build()
        okHttp.newCall(request).execute().use { response ->
            // 404: no release yet, or the repository is private.
            if (response.code == 404) throw NotFound()
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            parseRelease(json.parseToJsonElement(response.body.string()).jsonObject)
        }
    }

    private fun parseRelease(obj: JsonObject): UpdateInfo? {
        val tag = obj["tag_name"]?.jsonPrimitive?.content ?: return null
        val asset = obj["assets"]?.jsonArray
            ?.map { it.jsonObject }
            ?.firstOrNull { it["name"]?.jsonPrimitive?.content == APK_ASSET_NAME }
            ?: return null
        return UpdateInfo(
            version = tag.removePrefix("v").removePrefix("V"),
            tag = tag,
            downloadUrl = asset["browser_download_url"]?.jsonPrimitive?.content ?: return null,
            sizeBytes = asset["size"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 },
            notes = obj["body"]?.jsonPrimitive?.content.orEmpty().takeIf { it != "null" }.orEmpty(),
            htmlUrl = obj["html_url"]?.jsonPrimitive?.content.orEmpty(),
        )
    }

    private suspend fun downloadApk(info: UpdateInfo): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, UPDATE_DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // drop older downloads
        val target = File(dir, APK_ASSET_NAME)
        val partial = File(dir, "$APK_ASSET_NAME.part")
        val request = Request.Builder().url(info.downloadUrl).header("User-Agent", "music-tv-updater").build()
        try {
            downloadTo(request, partial, info)
        } catch (e: Throwable) {
            partial.delete() // don't leave a half APK behind (failure or cancellation)
            throw e
        }
        if (!partial.renameTo(target)) throw IOException("rename failed")
        target
    }

    private suspend fun downloadTo(request: Request, partial: File, info: UpdateInfo) = withContext(Dispatchers.IO) {
        okHttp.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body
            val total = body.contentLength().takeIf { it > 0 } ?: info.sizeBytes
            var lastEmit = -1
            var done = 0L
            body.byteStream().use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total != null) {
                            val percent = (done * 100 / total).toInt().coerceIn(0, 100)
                            if (percent != lastEmit) {
                                lastEmit = percent
                                _state.value = UpdateState.Downloading(info, percent / 100f)
                            }
                        }
                    }
                }
                    // A dropped connection ends the stream early: never hand a truncated APK to the installer.
                    if (total != null && done != total) throw IOException("download incomplete ($done of $total bytes)")
            }
        }
    }

    companion object {
        const val REPO = "jimmyjules/music-tv"
        const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO/releases/latest"
        const val APK_ASSET_NAME = "music-tv.apk"
        const val AUTHORITY_SUFFIX = ".updates.fileprovider"
        const val UPDATE_DIR = "updates"
        private const val APK_MIME = "application/vnd.android.package-archive"
        private const val KEY_LAST_CHECK = "last_auto_check"
        private const val KEY_DISMISSED = "dismissed_version"
        const val DAY_MS = 24L * 60 * 60 * 1000

        @Volatile private var instance: UpdateChecker? = null

        fun get(context: Context): UpdateChecker =
            instance ?: synchronized(this) {
                instance ?: UpdateChecker(context.applicationContext, AppGraph.get(context).okHttp).also { instance = it }
            }
    }
}
