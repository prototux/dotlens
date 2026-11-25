package net.prototux.dotlens.desktop

import androidx.compose.ui.window.application
import net.prototux.dotlens.desktop.shell.DesktopApp
import net.prototux.dotlens.desktop.shell.DesktopShell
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
    val shell = DesktopShell(DesktopGraph.create(options))
    application {
        DesktopApp(shell)
    }
}
