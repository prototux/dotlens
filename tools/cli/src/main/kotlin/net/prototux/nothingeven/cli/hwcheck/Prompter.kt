package net.prototux.nothingeven.cli.hwcheck

import java.io.BufferedReader
import java.io.PrintStream

/** The wearer's answer to "did you see it?". Skipped also stands for "no terminal to ask" (end of input). */
enum class Answer {
    Yes, No, Skipped;

    companion object {
        /** `y`/`yes`, `n`/`no`, `s`/`skip`, any case; null for anything else. End of input (null line) is Skipped. */
        fun parse(line: String?): Answer? = when (line?.trim()?.lowercase()) {
            null -> Skipped
            "y", "yes" -> Yes
            "n", "no" -> No
            "s", "skip" -> Skipped
            else -> null
        }
    }
}

/** The guided check talks to the person at the glasses only through this, so tests can answer for them. */
interface Prompter {
    fun say(line: String)

    /** Asks until the answer is y, n or s. */
    fun confirm(question: String): Answer

    /** Waits for Enter. */
    fun pause(message: String)

    /** A number from 1 to [count], or null when the person types nothing (or input ends). */
    fun choose(question: String, count: Int): Int?
}

/** [Prompter] on a terminal. End of input answers every question with "skip" instead of hanging. */
class ConsolePrompter(
    private val input: BufferedReader = System.`in`.bufferedReader(),
    private val out: PrintStream = System.out,
) : Prompter {
    override fun say(line: String) = out.println(line)

    override fun confirm(question: String): Answer {
        while (true) {
            out.print("$question [y/n/s(kip)] ")
            out.flush()
            Answer.parse(input.readLine())?.let { return it }
            out.println("Please type y, n or s.")
        }
    }

    override fun pause(message: String) {
        out.print("$message [Enter] ")
        out.flush()
        input.readLine()
    }

    override fun choose(question: String, count: Int): Int? {
        while (true) {
            out.print("$question [1-$count, Enter to cancel] ")
            out.flush()
            val line = input.readLine()?.trim()
            if (line.isNullOrEmpty()) return null
            line.toIntOrNull()?.takeIf { it in 1..count }?.let { return it }
            out.println("Please type a number from 1 to $count.")
        }
    }
}
