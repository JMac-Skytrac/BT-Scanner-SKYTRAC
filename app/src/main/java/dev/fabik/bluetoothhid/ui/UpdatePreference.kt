package dev.fabik.bluetoothhid.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import dev.fabik.bluetoothhid.utils.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * SKYTRAC build only: "Check for updates" in Settings > About. One button that walks through
 * check -> download -> install; long-press opens the GitHub release page to download by hand.
 */
@Composable
fun UpdatePreference() {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val updater = remember { AppUpdater(context) }

    var status by remember { mutableStateOf("Build ${updater.installedBuild}. Tap to check GitHub for a newer build.") }
    var busy by remember { mutableStateOf(false) }
    var available by remember { mutableStateOf<AppUpdater.Available?>(null) }
    var downloaded by remember { mutableStateOf<File?>(null) }

    val title = when {
        busy -> if (available == null) "Checking for updates…" else "Downloading…"
        downloaded != null || available != null -> "Install build ${available?.build}"
        else -> "Check for updates"
    }

    ButtonPreference(
        title = title,
        desc = status,
        icon = Icons.Default.SystemUpdate,
        enabled = !busy,
        onLongClick = { uriHandler.openUri(updater.releasePage) }
    ) {
        downloaded?.let { status = updater.install(it); return@ButtonPreference }
        val a = available
        busy = true
        scope.launch {
            try {
                if (a == null) {
                    val found = withContext(Dispatchers.IO) { updater.check() }
                    available = found
                    status = when {
                        found == null -> "Up to date (build ${updater.installedBuild})."
                        updater.keyDiffers(found) -> "Build ${found.build} is signed with a different key: " +
                                "uninstall this app once, then install from the release page (long-press)."
                        else -> "Build ${found.build} is ready (${found.size / 1_000_000} MB). Tap to download and install."
                    }
                } else {
                    val file = withContext(Dispatchers.IO) {
                        updater.download(a) { pct -> status = "Downloading build ${a.build}… $pct%" }
                    }
                    downloaded = file
                    status = updater.install(file)
                }
            } catch (e: Exception) {
                status = "Update failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }
}
