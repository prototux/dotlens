package net.prototux.dotlens.core.net

import java.io.File

/**
 * Finds network APIs used outside :core:net (PLAN §2: "the architecture test bans HttpClient, java.net.URL,
 * HttpURLConnection, java.net.Socket and any third-party HTTP client outside :core:net and :platform:* BLE code").
 * Line based: comments are skipped, string contents are not (a banned name inside a string is rare and
 * cheap to rename).
 */
internal object NetworkApiScanner {
    data class Rule(val pattern: Regex, val why: String)

    data class Violation(val path: String, val line: Int, val text: String, val why: String) {
        override fun toString(): String = "$path:$line  $why  |  ${text.trim()}"
    }

    data class Result(val scanned: List<String>, val violations: List<Violation>)

    val rules: List<Rule> = listOf(
        // Any constructor call: `HttpClient(engine)`, `HttpClient { }` (engine from ServiceLoader, so OkHttp without
        // the policy) or the lambda on the next line. Imports and `: HttpClient` type positions are not calls.
        // Ktor's MockEngine opens no connection: in-process fake servers (`dotlens sim-ai`) may build on it.
        Rule(Regex("""^(?!\s*import\s).*(?<!:\s{0,8})\bHttpClient\s*([({](?!\s*MockEngine\b)|$)"""), "Ktor client built outside HttpFactory"),
        Rule(Regex("""\bio\.ktor\.client\.engine\b(?!\.mock\b)"""), "Ktor engine chosen outside :core:net"),
        Rule(Regex("""\bimport\s+java\.net\.\*"""), "java.net wildcard import"),
        Rule(Regex("""\bjava\.net\.(URL|URLConnection|HttpURLConnection|Socket|ServerSocket|DatagramSocket|MulticastSocket|InetAddress|Inet4Address|Inet6Address|InetSocketAddress)\b"""), "java.net I/O type"),
        Rule(Regex("""\b(Https?URLConnection|URLConnection)\b"""), "URL connection"),
        Rule(Regex("""\b(URL|Socket|ServerSocket|DatagramSocket)\s*\("""), "socket or URL constructor"),
        Rule(Regex("""\.(openConnection|openStream)\s*\("""), "URL I/O"),
        Rule(Regex("""\bInet(4|6)?Address\s*\.\s*getBy"""), "DNS lookup"),
        Rule(Regex("""\bjava\.net\.http\b"""), "JDK HttpClient"),
        Rule(Regex("""\bjava\.nio\.channels\.(SocketChannel|ServerSocketChannel|DatagramChannel|AsynchronousSocketChannel)\b"""), "socket channel"),
        Rule(Regex("""\b(okhttp3|com\.squareup\.okhttp)\b|\bOkHttpClient\b"""), "OkHttp outside :core:net"),
        Rule(Regex("""\b(retrofit2|org\.apache\.http|org\.apache\.hc|com\.android\.volley|com\.github\.kittinunf\.fuel|org\.eclipse\.jetty\.client|io\.netty|org\.java_websocket|org\.asynchttpclient|android\.net\.http|com\.google\.api\.client\.http)\b"""), "third-party HTTP client"),
        Rule(Regex("""\bandroid\.webkit\b"""), "WebView loads arbitrary URLs"),
        Rule(Regex("""\bDownloadManager\b"""), "Android DownloadManager"),
    )

    private val skippedDirs = setOf("build", ".gradle", ".git", ".idea", ".kotlin", "node_modules")
    private val sourceExtensions = setOf("kt", "kts", "java")
    private val testSourceSet = Regex("""(^|/)src/[^/]*[Tt]est[^/]*/""")
    private val platformBle = Regex("""^platform/[^/]+/src/[^/]+/(kotlin|java)/(.+/)?ble/""")

    /** :core:net itself, and BLE code of a platform module. */
    fun isExempt(path: String): Boolean = path.startsWith("core/net/") || platformBle.containsMatchIn(path)

    /** Every main source file under a `src/` directory of [root], except test source sets and build output. */
    fun scan(root: File): Result {
        val files = root.walkTopDown()
            .onEnter { it == root || it.name !in skippedDirs }
            .filter { it.isFile && it.extension in sourceExtensions }
            .map { it to it.relativeTo(root).invariantSeparatorsPath }
            .filter { (_, path) -> "/src/" in "/$path" && !testSourceSet.containsMatchIn(path) }
            .sortedBy { it.second }
            .toList()
        val violations = files.filterNot { isExempt(it.second) }.flatMap { (file, path) -> scanText(path, file.readText()) }
        return Result(files.map { it.second }, violations)
    }

    fun scanText(path: String, text: String): List<Violation> {
        if (isExempt(path)) return emptyList()
        val out = mutableListOf<Violation>()
        var inBlockComment = false
        text.lineSequence().forEachIndexed { index, raw ->
            val (code, stillInComment) = stripComments(raw, inBlockComment)
            inBlockComment = stillInComment
            for (rule in rules) {
                if (rule.pattern.containsMatchIn(code)) out += Violation(path, index + 1, raw, rule.why)
            }
        }
        return out
    }

    /** Removes `/* */` and `//` comments; a `//` preceded by a non-blank character (as in `https://`) is kept. */
    private fun stripComments(line: String, inBlockComment: Boolean): Pair<String, Boolean> {
        val code = StringBuilder()
        var inBlock = inBlockComment
        var i = 0
        while (i < line.length) {
            if (inBlock) {
                val end = line.indexOf("*/", i)
                if (end < 0) return code.toString() to true
                inBlock = false
                i = end + 2
                continue
            }
            if (line.startsWith("/*", i)) {
                inBlock = true
                i += 2
                continue
            }
            if (line.startsWith("//", i) && (i == 0 || line[i - 1].isWhitespace())) break
            code.append(line[i])
            i++
        }
        return code.toString() to false
    }
}
