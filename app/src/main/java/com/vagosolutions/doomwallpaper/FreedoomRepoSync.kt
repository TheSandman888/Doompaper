package com.vagosolutions.doomwallpaper

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Links directly to https://github.com/freedoom/freedoom releases to download and extract
 * freedoom1.wad into app-private storage, or imports a user-selected local .wad file.
 */
object FreedoomRepoSync {

    const val REPO_URL = "https://github.com/freedoom/freedoom"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/freedoom/freedoom/releases/latest"
    private const val FALLBACK_ZIP_URL =
        "https://github.com/freedoom/freedoom/releases/download/v0.13.0/freedoom-0.13.0.zip"
    private const val FALLBACK_TAG = "v0.13.0"

    private const val KEY_WAD_PATH = "active_wad_path"
    private const val KEY_WAD_LABEL = "active_wad_label"
    private const val CACHED_FREEDOOM1_NAME = "freedoom1_repo.wad"
    private const val CACHED_FREEDOOM2_NAME = "freedoom2_repo.wad"
    private const val CUSTOM_WAD_NAME = "custom_import.wad"

    @Volatile
    private var loadedForCurrentProcess = false
    private val syncLock = Any()

    data class SyncStatus(
        val packLabel: String,
        val isExternalPack: Boolean,
        val detail: String,
        val levelCount: Int = DoomMissionCatalog.missions.size
    )

    fun currentStatus(context: Context): SyncStatus {
        val prefs = context.getSharedPreferences(DoomWallpaperService.PREFS_NAME, Context.MODE_PRIVATE)
        val path = prefs.getString(KEY_WAD_PATH, null)
        val label = prefs.getString(KEY_WAD_LABEL, null)
        val file = path?.let { File(it) }
        val count = DoomMissionCatalog.missions.size
        return if (file != null && file.exists() && label != null) {
            SyncStatus(
                packLabel = label,
                isExternalPack = true,
                detail = "Active WAD: ${file.name} (${file.length() / (1024 * 1024)} MB • $count maps)",
                levelCount = count
            )
        } else {
            SyncStatus(
                packLabel = "Built-in Retro",
                isExternalPack = false,
                detail = "Bring your own .WAD or sync open-source Freedoom (Phase 1 & 2)",
                levelCount = count
            )
        }
    }

    fun ensureLoadedIfCached(context: Context) {
        if (loadedForCurrentProcess) return
        synchronized(syncLock) {
            if (loadedForCurrentProcess) return
            val prefs = context.getSharedPreferences(DoomWallpaperService.PREFS_NAME, Context.MODE_PRIVATE)
            val path = prefs.getString(KEY_WAD_PATH, null)
            val label = prefs.getString(KEY_WAD_LABEL, null)
            if (path != null && label != null) {
                val file = File(path)
                if (file.exists() && file.length() > 64L) {
                    val res = FreedoomWadLoader.loadIntoAssets(file, label)
                    if (res.success) {
                        loadedForCurrentProcess = true
                        return
                    }
                }
            }
            loadedForCurrentProcess = true
        }
    }

    fun syncFromGitHub(
        context: Context,
        phase: Int = 1,
        onProgress: (message: String, progress: Float) -> Unit
    ): FreedoomWadLoader.LoadResult {
        return synchronized(syncLock) {
            val wadFile1 = File(context.filesDir, CACHED_FREEDOOM1_NAME)
            val wadFile2 = File(context.filesDir, CACHED_FREEDOOM2_NAME)
            val targetWad = if (phase == 2) wadFile2 else wadFile1
            val targetSuffix = if (phase == 2) "freedoom2.wad" else "freedoom1.wad"
            val phaseTag = if (phase == 2) "Phase 2" else "Phase 1"
            val prefs = context.getSharedPreferences(DoomWallpaperService.PREFS_NAME, Context.MODE_PRIVATE)

            // If this Freedoom phase WAD was already extracted from an earlier sync, load immediately!
            if (targetWad.exists() && targetWad.length() > 1024 * 1024L) {
                val cachedLabel = "Freedoom $phaseTag"
                onProgress("Loading cached $targetSuffix campaign...", 0.72f)
                val loadRes = FreedoomWadLoader.loadIntoAssets(targetWad, cachedLabel)
                if (loadRes.success) {
                    prefs.edit()
                        .putString(KEY_WAD_PATH, targetWad.absolutePath)
                        .putString(KEY_WAD_LABEL, cachedLabel)
                        .apply()
                    loadedForCurrentProcess = true
                    return@synchronized loadRes
                }
            }

            val (releaseTag, zipUrl) = resolveLatestReleaseZip(onProgress)
            val packLabel = "Freedoom $phaseTag ($releaseTag)"

            val tempZip = File(context.cacheDir, "freedoom_download.zip")
            val tempWad1 = File(context.filesDir, "$CACHED_FREEDOOM1_NAME.tmp")
            val tempWad2 = File(context.filesDir, "$CACHED_FREEDOOM2_NAME.tmp")
            try {
                onProgress("Downloading Freedoom $releaseTag archive...", 0.08f)
                downloadFileWithRedirects(zipUrl, tempZip) { downloaded, total ->
                    val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.45f
                    val mb = downloaded / (1024f * 1024f)
                    onProgress(String.format("Downloading Freedoom (%s): %.1f MB", releaseTag, mb), 0.08f + frac * 0.64f)
                }

                onProgress("Extracting Freedoom Phase 1 & 2 WADs...", 0.76f)
                var extracted1 = false
                var extracted2 = false
                ZipInputStream(BufferedInputStream(tempZip.inputStream())).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val lower = entry.name.lowercase()
                        if (!entry.isDirectory && lower.endsWith("freedoom1.wad")) {
                            copyStreamToFile(zis, tempWad1)
                            extracted1 = true
                        } else if (!entry.isDirectory && lower.endsWith("freedoom2.wad")) {
                            copyStreamToFile(zis, tempWad2)
                            extracted2 = true
                        }
                        zis.closeEntry()
                        if (extracted1 && extracted2) break
                    }
                }
                tempZip.delete()

                if (extracted1 && tempWad1.exists() && tempWad1.length() > 64L) {
                    moveFile(tempWad1, wadFile1)
                } else {
                    tempWad1.delete()
                }
                if (extracted2 && tempWad2.exists() && tempWad2.length() > 64L) {
                    moveFile(tempWad2, wadFile2)
                } else {
                    tempWad2.delete()
                }

                if (!targetWad.exists() || targetWad.length() < 64L) {
                    return@synchronized FreedoomWadLoader.LoadResult(
                        success = false,
                        packLabel = packLabel,
                        errorMessage = "$targetSuffix not found in GitHub release zip"
                    )
                }

                onProgress("Building full campaign & NavMesh from $targetSuffix...", 0.90f)
                val loadRes = FreedoomWadLoader.loadIntoAssets(targetWad, packLabel)
                if (loadRes.success) {
                    prefs.edit()
                        .putString(KEY_WAD_PATH, targetWad.absolutePath)
                        .putString(KEY_WAD_LABEL, packLabel)
                        .apply()
                    loadedForCurrentProcess = true
                }
                loadRes
            } catch (t: Throwable) {
                tempZip.delete()
                tempWad1.delete()
                tempWad2.delete()
                FreedoomWadLoader.LoadResult(
                    success = false,
                    packLabel = packLabel,
                    errorMessage = t.message ?: "Network error syncing Freedoom repo"
                )
            }
        }
    }

    private fun copyStreamToFile(zis: ZipInputStream, dest: File) {
        FileOutputStream(dest).use { fos ->
            val buf = ByteArray(16384)
            while (true) {
                val read = zis.read(buf)
                if (read <= 0) break
                fos.write(buf, 0, read)
            }
        }
    }

    private fun moveFile(src: File, dest: File) {
        if (dest.exists()) dest.delete()
        if (!src.renameTo(dest)) {
            src.copyTo(dest, overwrite = true)
            src.delete()
        }
    }

    fun importLocalWad(context: Context, uri: Uri): FreedoomWadLoader.LoadResult {
        return synchronized(syncLock) {
            val dest = File(context.filesDir, CUSTOM_WAD_NAME)
            val tmp = File(context.filesDir, "$CUSTOM_WAD_NAME.tmp")
            try {
                val displayName = queryDisplayName(context, uri) ?: "Custom WAD"
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tmp).use { output ->
                        input.copyTo(output, bufferSize = 16384)
                    }
                } ?: return@synchronized FreedoomWadLoader.LoadResult(
                    success = false,
                    packLabel = displayName,
                    errorMessage = "Unable to open selected WAD file"
                )

                val label = displayName.substringBeforeLast('.').ifBlank { "Custom WAD" }
                val res = FreedoomWadLoader.loadIntoAssets(tmp, label)
                if (res.success) {
                    if (dest.exists()) dest.delete()
                    if (!tmp.renameTo(dest)) {
                        tmp.copyTo(dest, overwrite = true)
                        tmp.delete()
                    }
                    context.getSharedPreferences(DoomWallpaperService.PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_WAD_PATH, dest.absolutePath)
                        .putString(KEY_WAD_LABEL, label)
                        .apply()
                    loadedForCurrentProcess = true
                } else {
                    tmp.delete()
                }
                res
            } catch (t: Throwable) {
                tmp.delete()
                FreedoomWadLoader.LoadResult(
                    success = false,
                    packLabel = "Custom WAD",
                    errorMessage = t.message ?: "Failed to import WAD"
                )
            }
        }
    }

    fun resetToBuiltIn(context: Context) {
        synchronized(syncLock) {
            context.getSharedPreferences(DoomWallpaperService.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_WAD_PATH)
                .remove(KEY_WAD_LABEL)
                .apply()
            DoomMissionCatalog.resetBuiltIn()
            DoomStatusBar.resetBuiltIn()
            DoomSprites.resetBuiltIn()
            DoomTextures.resetBuiltIn()
            loadedForCurrentProcess = true
        }
    }

    private fun resolveLatestReleaseZip(
        onProgress: (message: String, progress: Float) -> Unit
    ): Pair<String, String> {
        onProgress("Checking github.com/freedoom/freedoom...", 0.03f)
        return runCatching {
            val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Doompaper-Android")
            }
            try {
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val tag = json.optString("tag_name", FALLBACK_TAG)
                    val assets = json.optJSONArray("assets")
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            val name = asset.optString("name", "")
                            if (name.startsWith("freedoom-") && name.endsWith(".zip") && !name.contains("freedm")) {
                                val url = asset.optString("browser_download_url", "")
                                if (url.isNotEmpty()) return@runCatching tag to url
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            FALLBACK_TAG to FALLBACK_ZIP_URL
        }.getOrDefault(FALLBACK_TAG to FALLBACK_ZIP_URL)
    }

    private fun downloadFileWithRedirects(
        startUrl: String,
        dest: File,
        onBytes: (downloaded: Long, total: Long) -> Unit
    ) {
        var currentUrl = startUrl
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Doompaper-Android")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IllegalStateException("Empty redirect location")
                currentUrl = URL(URL(currentUrl), location).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("HTTP $code downloading Freedoom archive")
            }
            val total = conn.contentLengthLong
            try {
                conn.inputStream.use { input ->
                    FileOutputStream(dest).use { output ->
                        val buf = ByteArray(16384)
                        var downloaded = 0L
                        var lastReport = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            if (downloaded - lastReport >= 256 * 1024L || downloaded == total) {
                                lastReport = downloaded
                                onBytes(downloaded, total)
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            return
        }
        throw IllegalStateException("Too many redirects downloading Freedoom")
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
        }.getOrNull()
    }
}
