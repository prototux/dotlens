package net.prototux.dotlens.cli

import net.prototux.dotlens.cli.hwcheck.hwcheck
import net.prototux.dotlens.cli.protosync.ProtoSyncArgs
import net.prototux.dotlens.cli.protosync.ProtoSyncCommand
import net.prototux.dotlens.platform.desktop.AppDirs
import kotlin.system.exitProcess

private const val USAGE =
    "usage: dotlens <sim-demo [-v]|sim-features [-v]|sim-ring [-v]|sim-ai [-v]|sim-apps [-v]|sim-firmware [-v]|ask \"<question>\" [--config <file>] [-v]|" +
        "conversate-eval <labelled.json> [--model rules|laya|jev] [--config <file>] [--json] [-v]|hwcheck [--hold <min>] [--rescan] [--out <file>]|capture|guide|replay|scrub|proto-sync> ..."

fun main(args: Array<String>) {
    // D59: the commands that read the desktop app's files move the codename's directories first, like the app.
    if (args.firstOrNull() in setOf("ask", "conversate-eval", "hwcheck")) AppDirs().migrateFromCodename(System.err::println)
    val code = when (args.firstOrNull()) {
        "sim-demo" -> SimDemo(verbose = "-v" in args).run()
        "sim-features" -> SimFeatures(verbose = "-v" in args).run()
        "sim-ring" -> SimRing(verbose = "-v" in args).run()
        "sim-ai" -> SimAi(verbose = "-v" in args).run()
        "sim-apps" -> SimApps(verbose = "-v" in args).run()
        "sim-firmware" -> SimFirmware(verbose = "-v" in args).run()
        "ask" -> ask(args.drop(1))
        "conversate-eval" -> conversateEval(args.drop(1))
        "proto-sync" -> ProtoSyncArgs.parse(args.drop(1))?.let { ProtoSyncCommand(it).run() }
            ?: 2.also { System.err.println(ProtoSyncArgs.USAGE) }
        "hwcheck" -> hwcheck(args.drop(1))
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

private fun conversateEval(args: List<String>): Int {
    fun option(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    val model = option("--model")
    val config = option("--config")
    val withValue = setOf("--model", "--config")
    val files = args.filterIndexed { i, a -> !a.startsWith("-") && (i == 0 || args[i - 1] !in withValue) }
    val badModel = model != null && model !in setOf("rules", "laya", "jev")
    if (files.size != 1 || badModel || ("--model" in args && model == null) || ("--config" in args && config == null)) {
        System.err.println(USAGE)
        return 2
    }
    val configFile = config?.let { java.nio.file.Paths.get(it) } ?: Ask.defaultConfig()
    return ConversateEvalCommand(java.nio.file.Paths.get(files.single()), model, configFile, json = "--json" in args, verbose = "-v" in args).run()
}
