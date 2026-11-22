package net.prototux.nothingeven.cli

fun main(args: Array<String>) {
    System.err.println("usage: ne <capture|guide|hwcheck|replay|scrub|proto-sync> ...")
    if (args.isEmpty()) kotlin.system.exitProcess(2)
}
