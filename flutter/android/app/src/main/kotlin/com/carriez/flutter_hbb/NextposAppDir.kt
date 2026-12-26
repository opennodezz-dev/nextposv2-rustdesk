package com.carriez.flutter_hbb

/**
 * NextPOS: the folder RustDesk keeps its ID, keys and settings in (NXTPOSV2RS-82).
 *
 * RustDesk's own Flutter screen tells the service this folder on its first run. A support app that NextPOS installs
 * and only ever turns on through the private service never opens that screen, so the service had no folder, and
 * RustDesk never started: no ID, no secret, nobody could connect. The service now uses the same folder itself when it
 * hasn't been told: Flutter's own data folder, which is what the screen would have sent (path_provider's documents
 * folder on Android is `PathUtils.getDataDirectory`).
 */
object NextposAppDir {
    fun resolve(saved: String?, flutterDataDir: () -> String): String =
        if (saved.isNullOrEmpty()) flutterDataDir() else saved
}
