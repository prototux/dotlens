package net.prototux.nothingeven.cli

import kotlin.system.exitProcess

private const val USAGE =
    "usage: ne <sim-demo [-v]|sim-features [-v]|sim-ring [-v]|sim-ai [-v]|ask \"<question>\" [--config <file>] [-v]|capture|guide|hwcheck|replay|scrub|proto-sync> ..."

fun main(args: Array<String>) {
    val code = when (args.firstOrNull()) {
        "sim-demo" -> SimDemo(verbose = "-v" in args).run()
        "sim-features" -> SimFeatures(verbose = "-v" in args).run()
        "sim-ring" -> SimRing(verbose = "-v" in args).run()
        "sim-ai" -> SimAi(verbose = "-v" in args).run()
        "ask" -> ask(args.drop(1))
        else -> {
            System.err.println(USAGE)
            2
        }
    }
    exitProcess(code)
}

private fun ask(args: List<String>): Int {
    val config = args.indexOf("--config").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    val words = args.filterIndexed { i, a -> a != "-v" && a != "--config" && (i == 0 || args[i - 1] != "--config") }
    if (words.size != 1 || ("--config" in args && config == null)) {
        System.err.println(USAGE)
        return 2
    }
    return Ask(words.single(), config?.let { java.nio.file.Paths.get(it) } ?: Ask.defaultConfig(), verbose = "-v" in args).run()
}
