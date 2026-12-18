package com.music.bitchord.data

import android.content.Context
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LocalMusicScanMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android TV local & USB music integration.
 *
 * Instead of bypassing [LocalLibraryIndex] with a synchronous per-open
 * `MediaMetadataRetriever` walk, TV shares the unified [LocalLibraryIndex] +
 * [LocalStorageVolumes] pipeline — gaining persistent `v2` caching,
 * [FastAudioTagReader] metadata, [LocalArtwork] embedded & sidecar covers,
 * `.cue` sheet support, unmount wipe protection, and reactive USB hot-plug
 * refreshes via [LocalLibraryIndex.changes].
 */
object TvUsbMusic {

    @Volatile
    var isInstalled: Boolean = false
        private set

    /**
     * Marks this process as the Android TV build during `TvStartup` (before
     * `Application.onCreate` initializes [AppSettings]) so TV local & USB reads
     * route through [LocalLibraryIndex].
     */
    fun install() {
        isInstalled = true
    }

    /**
     * True when this TV process can immediately scan local or external USB
     * storage (storage permission granted, All-Files access granted, or at
     * least one readable external USB volume is mounted).
     */
    suspend fun canScanNow(context: Context): Boolean {
        val appContext = context.applicationContext
        return LocalMediaRepository.hasStoragePermission(appContext) ||
            LocalFileOps.hasAllFilesAccess() ||
            withContext(Dispatchers.IO) {
                LocalStorageVolumes.readableExternalVolumes(appContext).isNotEmpty()
            }
    }

    /**
     * Activates [LocalMusicScanMode.ALL_FOLDERS] on fresh TV installs (TV has
     * no phone folder-setup wizard and expects "On This Device" / USB drives
     * to index immediately) and kicks off a non-blocking refresh when storage
     * permission or a readable external USB volume is available.
     * Must be called after [AppSettings.init].
     */
    suspend fun ensureInitialized(context: Context) {
        val appContext = context.applicationContext
        if (AppSettings.localMusicScanMode.value == LocalMusicScanMode.NOT_CONFIGURED) {
            AppSettings.setLocalMusicScanMode(LocalMusicScanMode.ALL_FOLDERS)
        }
        if (canScanNow(appContext)) {
            LocalLibraryIndex.refreshIfConfigured(
                appContext,
                LocalLibraryIndex.RefreshReason.SETTINGS_OR_PERMISSION,
            )
        }
    }
}
