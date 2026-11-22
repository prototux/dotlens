package net.prototux.nothingeven.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import net.prototux.nothingeven.ui.NothingEvenApp
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val options = DesktopOptions.parse(args) ?: run {
        System.err.println(DesktopOptions.USAGE)
        exitProcess(2)
    }
    if (options.help) {
        println(DesktopOptions.USAGE)
        return
    }
    val graph = DesktopGraph.create(options)
    application {
        Window(
            onCloseRequest = {
                graph.close()
                exitApplication()
            },
            title = "NothingEven",
            state = rememberWindowState(width = 1100.dp, height = 820.dp),
        ) {
            NothingEvenApp(graph)
        }
    }
}
