package net.prototux.nothingeven

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.prototux.nothingeven.platform.android.permissions.canStartLinkService
import net.prototux.nothingeven.platform.android.permissions.missingRuntimePermissions
import net.prototux.nothingeven.service.LinkService
import net.prototux.nothingeven.ui.NothingEvenApp

/**
 * The shared UI on the phone. While visible it starts the link service whenever glasses are paired: only a
 * foreground Activity may start it (Android 12+), and only with BLUETOOTH_CONNECT granted (Android 14+).
 */
class MainActivity : ComponentActivity() {
    private val graph get() = (application as NothingEvenApplication).graph
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startLinkIfPaired() }
    private var watch: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NothingEvenApp(graph) }
        val missing = missingRuntimePermissions(this)
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }

    override fun onStart() {
        super.onStart()
        watch = CoroutineScope(Dispatchers.Default).launch {
            graph.devices.pairing.collect { startLinkIfPaired() }
        }
    }

    override fun onStop() {
        watch?.cancel()
        super.onStop()
    }

    /** Idempotent: a start while the service runs is a no-op there. */
    private fun startLinkIfPaired() {
        val paired = graph.devices.pairing.value?.lenses?.isNotEmpty() == true
        if (paired && canStartLinkService(this)) LinkService.start(this)
    }
}
