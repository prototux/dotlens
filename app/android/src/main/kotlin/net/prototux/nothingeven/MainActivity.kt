package net.prototux.nothingeven

import android.content.Intent
import android.content.IntentSender
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.prototux.nothingeven.platform.android.companion.AndroidCompanion
import net.prototux.nothingeven.platform.android.permissions.Permission
import net.prototux.nothingeven.platform.android.permissions.canStartLinkService
import net.prototux.nothingeven.platform.android.permissions.granted
import net.prototux.nothingeven.platform.android.permissions.missingRuntimePermissions
import net.prototux.nothingeven.service.LinkService
import net.prototux.nothingeven.ui.NothingEvenApp
import net.prototux.nothingeven.ui.shell.Navigator

/**
 * The shared UI on the phone. While visible it starts the link service whenever glasses are paired: only a
 * foreground Activity may start it (Android 12+), and only with BLUETOOTH_CONNECT granted (Android 14+). It asks
 * for READ_CALENDAR when the dashboard's calendar is switched to the phone's calendars. Until the first-run flow
 * is done, that flow asks for the permissions (with its reasons) instead of a prompt at start.
 */
class MainActivity : ComponentActivity() {
    private val graph get() = (application as NothingEvenApplication).graph
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startLinkIfPaired() }
    private val calendarPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) graph.diagnostics.append("phone calendar: READ_CALENDAR denied; the calendar widget stays empty")
    }
    private val onePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        graph.permissionGate.answered()
        startLinkIfPaired()
    }
    /** D50: Android's companion dialog and the battery prompt, answered here and handed to the graph. */
    private val companionDialog = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        graph.companion.dialogResult(r.resultCode, r.data)
    }
    private val batteryPrompt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { graph.companion.batteryResult() }
    private val companionLauncher = object : AndroidCompanion.Launcher {
        override fun dialog(sender: IntentSender) = runOnUiThread { companionDialog.launch(IntentSenderRequest.Builder(sender).build()) }

        override fun settings(intent: Intent) = runOnUiThread { batteryPrompt.launch(intent) }
    }
    private var watch: Job? = null

    /** The shell's tab stacks; the system back pops them and leaves the app at a tab's root. */
    private val navigator = Navigator()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge to edge is enforced from targetSdk 35 anyway; asking for it makes the bars transparent on Android 12-14
        // too, so every version looks the same. The shell pads itself (AppShell, safeDrawing).
        enableEdgeToEdge()
        setContent { NothingEvenApp(graph, navigator) }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!navigator.back()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        val settings = graph.settings.settings.value
        val missing = missingRuntimePermissions(this, phoneCalendar = AndroidGraph.usesPhoneCalendar(settings))
        if (settings.firstRunDone && missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }

    override fun onStart() {
        super.onStart()
        graph.permissionGate.prompt = { onePermission.launch(it) }
        graph.companion.launcher = companionLauncher
        watch = CoroutineScope(Dispatchers.Default).launch {
            // The user may have changed the association or the battery setting in the system settings meanwhile.
            launch { graph.background.refresh() }
            launch { graph.devices.pairing.collect { startLinkIfPaired() } }
            // Changes only: the value at start was part of onCreate's request.
            graph.settings.settings.map { AndroidGraph.usesPhoneCalendar(it) }.distinctUntilChanged().drop(1).collect { phone ->
                if (phone && !granted(this@MainActivity, Permission.READ_CALENDAR)) {
                    runOnUiThread { calendarPermission.launch(Permission.READ_CALENDAR) }
                }
            }
        }
    }

    override fun onStop() {
        graph.permissionGate.prompt = null
        graph.companion.launcher = null
        watch?.cancel()
        super.onStop()
    }

    /** Idempotent: a start while the service runs is a no-op there. */
    private fun startLinkIfPaired() {
        val paired = graph.devices.pairing.value?.lenses?.isNotEmpty() == true
        if (paired && canStartLinkService(this)) LinkService.start(this)
    }
}
