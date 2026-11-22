package net.prototux.nothingeven.cli

import kotlin.system.exitProcess

private const val USAGE = "usage: ne <sim-demo [-v]|sim-features [-v]|sim-ring [-v]|capture|guide|hwcheck|replay|scrub|proto-sync> ..."

fun main(args: Array<String>) {
    val code = when (args.firstOrNull()) {
        "sim-demo" -> SimDemo(verbose = "-v" in args).run()
        "sim-features" -> SimFeatures(verbose = "-v" in args).run()
        "sim-ring" -> SimRing(verbose = "-v" in args).run()
        else -> {
            System.err.println(USAGE)
            2
        }
    }
    exitProcess(code)
}
