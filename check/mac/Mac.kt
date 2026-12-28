package pass.link

import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/*
 * Uses the app on a Mac the way a person does, with the phone's real connection code on the other end, and takes pictures.
 * Run it with check/mac/run.sh.
 */

private val shots = File("shots").apply { mkdirs() }
private val home = File("/tmp/pass-check").apply { deleteRecursively(); mkdirs() }
private val saved = File(home, "Saved").apply { mkdirs() }
private var bad = 0
private var number = 20

private fun run(vararg command: String, seconds: Long = 40): Pair<Int, String> {
    val process = ProcessBuilder(*command).redirectErrorStream(true).start()
    val said = StringBuilder()
    val reader = Thread { process.inputStream.bufferedReader().forEachLine { synchronized(said) { said.appendLine(it) } } }.apply { isDaemon = true; start() }
    val ended = process.waitFor(seconds, TimeUnit.SECONDS)
    if (!ended) process.destroyForcibly()
    reader.join(1000)
    return (if (ended) process.exitValue() else -1) to synchronized(said) { said.toString().trim() }
}

private fun shot(name: String) = run("/usr/sbin/screencapture", "-x", File(shots, "%02d-%s.png".format(++number, name)).path)
/** Films the screen for so long, or until [end]. */
private class Film(name: String, seconds: Int) {
    private val file = File(shots, "$name.mov")
    private val process = ProcessBuilder("/usr/sbin/screencapture", "-x", "-v", "-V", "$seconds", file.path).redirectErrorStream(true).start()
    init { Thread.sleep(1500) }
    fun end() {
        process.waitFor(120, TimeUnit.SECONDS)
        // Smaller, and any browser plays it.
        val small = File(file.path.removeSuffix(".mov") + ".mp4")
        if (run("avconvert", "-s", file.path, "-o", small.path, "-p", "Preset1280x720", "--replace", seconds = 120).first == 0) file.delete()
    }
}

private fun check(what: String, good: Boolean) { println((if (good) "ok   " else "FAIL ") + what); if (!good) { bad++; shot("fail-$bad") } }
private fun hands(vararg words: String) = run("/tmp/pass-hands", *words)
private fun names() = hands("names").second.lines().map { it.substringAfter('\t') }
private fun press(name: String): Boolean { val (end, said) = hands("press", name); if (end != 0) println("   $said"); Thread.sleep(500); return end == 0 }

private fun until(what: String, seconds: Int = 12, test: () -> Boolean): Boolean {
    val end = System.nanoTime() + seconds * 1_000_000_000L
    while (System.nanoTime() < end) { if (test()) return true; Thread.sleep(250) }
    println("   never: $what")
    return false
}
private fun sees(name: String, seconds: Int = 12) = until("\"$name\"", seconds) { names().any { name in it } }.also { if (!it) println("   there is: " + names().distinct().joinToString(" | ")) }

private class Phone : Link.Events, Outbox.Events {
    val folder = File(home, "phone").apply { mkdirs() }
    val downloads = File(folder, "Download")
    val got = LinkedBlockingQueue<Received>()
    val ends = LinkedBlockingQueue<PairingEnd>()
    val outbox = Outbox(null, this)
    val link = Link(Identity.loadOrCreate(File(folder, "identity")), { "Note 20" }, before, Inbox({ FolderPlace { downloads } }, FolderPlace { File(folder, "images") }, true), outbox, this, { System.nanoTime() / 1_000_000 })
    init { outbox.start(); link.start() }
    override fun log(line: String) = println("   phone: $line")
    override fun changed() {}
    override fun received(item: Received) { got += item }
    override fun paired(with: Paired?) { before = with }
    override fun pairing(end: PairingEnd) { ends += end }
    override fun sent(item: Outgoing) {}
    override fun left(item: Outgoing) {}
    fun next(seconds: Long = 15): Received? = got.poll(seconds, TimeUnit.SECONDS)
    fun send(kind: String, label: String, text: String? = null, file: File? = null) = outbox.add(Outgoing(kind = kind, label = label, text = text, sources = listOfNotNull(file?.let(::FileSource))))
    fun stop() { link.stop(); outbox.stop() }
    companion object { var before: Paired? = null }
}

private fun start() = run("open", "--env", "PASS_HOME=$home/mac", "--env", "PASS_HOSTS=127.0.0.1", "mac/out/Pass.app")
private fun code() = names().firstOrNull { it.startsWith("Code ") }?.removePrefix("Code ")?.replace(" ", "")

fun main() {
    File(home, "mac").mkdirs()
    // Its own folder, because macOS asks before an app may use Downloads, and nobody is here to say yes.
    File(home, "mac/settings.json").writeText("""{"folder":"file://$saved/"}""")
    var phone = Phone()
    println(start().second)
    check("it shows the pairing screen by itself", sees("Scan with your phone")); shot("first-run")
    phone.link.openPairing()
    val first = code() ?: ""
    phone.link.pairWithCode("%04d".format(((first.toIntOrNull() ?: 0) + 1) % 10000))
    check("a wrong code makes a new one", phone.ends.poll(15, TimeUnit.SECONDS) == PairingEnd.WRONG_CODE && sees("That code was wrong"))
    phone.link.pairWithCode(code() ?: "0000")
    check("the right one pairs", phone.ends.poll(15, TimeUnit.SECONDS) == PairingEnd.DONE && sees("Note 20") && sees("Connected"))
    check("the list is empty", sees("Ready to receive"))
    Thread.sleep(1500); shot("paired")

    // The clipboard.
    var film = Film("clipboard", 25)
    run("sh", "-c", "printf 'npm create vite@latest' | pbcopy")
    check("the clipboard line shows what is copied", sees("npm create vite@latest"))
    press("Send clipboard to Note 20")
    check("and sends it", phone.next()?.text == "npm create vite@latest")
    val movie = File(home, "demo.mov").apply { writeBytes(ByteArray(48_000_000) { (it / 777).toByte() }) }
    println("   " + hands("copy", movie.path).second)
    check("a copied file shows with its size", sees("48 MB"))
    press("Send clipboard to Note 20")
    check("and arrives", phone.next()?.let { it.label == "demo.mov" && it.size == 48_000_000L } == true)
    hands("copyimage", "check/phone/picture.png")
    check("a copied picture shows", sees("Image"))
    press("Send clipboard to Note 20")
    check("and arrives as one to paste", phone.next()?.kind == "image")
    run("sh", "-c", "printf 'https://www.example.com/a?b=c' | pbcopy")
    press("Pass, "); Thread.sleep(500)
    hands("key")
    check("the shortcut sends without the popup", phone.next()?.run { kind == "link" && text == "https://www.example.com/a?b=c" } == true)
    check("and does not open it", names().none { it == "Clipboard" })

    film.end()

    // Arriving.
    film = Film("arriving", 20)
    phone.send("text", "x", "Flat 4, second gate ✓")
    check("text is copied", until("the clipboard") { run("pbpaste").second == "Flat 4, second gate ✓" })
    phone.send("files", "IMG_2041.png", file = File(home, "IMG_2041.png").apply { writeBytes(File("check/phone/picture.png").readBytes()) })
    check("a picture is saved", until("the file") { File(saved, "IMG_2041.png").exists() })
    phone.send("link", "x", "https://example.com/")
    check("a link opens in the browser", until("a browser", 20) { run("sh", "-c", "log show --last 1m --style compact --predicate 'process == \"Pass\"' >/dev/null 2>&1; pgrep -x Safari || pgrep -f 'Google Chrome'").first == 0 })
    Thread.sleep(1500)
    run("sh", "-c", "pkill -x Safari; pkill -x 'Google Chrome'; true")
    if (!names().any { it == "Clipboard" }) press("Pass, ")
    check("the list has all of it", sees("example.com, Link") && sees("IMG_2041.png") && sees("Flat 4, second gate ✓")); shot("list")
    phone.send("text", "x", "something else"); until("the clipboard") { run("pbpaste").second == "something else" }
    press("Copy Flat 4")
    check("clicking a row copies it again", run("pbpaste").second == "Flat 4, second gate ✓")

    film.end()

    // Dragging. The popup is closed and opens by itself.
    press("Pass, ")
    film = Film("dragging", 45)
    val places = listOf(Triple(movie.path, 160 to 60, "drag-top"), Triple("image", 160 to 90, "drag-over-clipboard"), Triple(File(home, "cv.pdf").apply { writeBytes(ByteArray(184_000)) }.path, 40 to 280, "drag-over-list"), Triple("https://gitmoji.dev/", 280 to 150, "drag-link"))
    for ((what, at, name) in places) {
        phone.downloads.deleteRecursively() // Or it would be called demo (1).mov.
        val (end, said) = run("/tmp/pass-hands", "drag", what, "${at.first}", "${at.second}", File(shots, "%02d-%s.png".format(++number, name)).path)
        val got = phone.next()
        val good = when (name) { "drag-top" -> got?.label == "demo.mov"; "drag-over-clipboard" -> got?.label == "from the web.png"; "drag-over-list" -> got?.label == "cv.pdf"; else -> got?.text == "https://gitmoji.dev/" }
        check("$name: opens, takes it and sends it", end == 0 && "dropped" in said && good)
        if (!good) println("   $said, the phone got ${got?.label ?: "nothing"}")
        check("$name: closes again", until("closed", 8) { names().none { it == "Clipboard" || it == "Received" } })
    }

    film.end()

    // The Share menu.
    println("   " + run("pluginkit", "-m", "-v", "-i", "dev.fuachie.pass.share").second)
    phone.downloads.deleteRecursively()
    val file = hands("share", movie.path)
    check("a file from the Share menu", phone.next(20)?.label == "demo.mov"); println("   " + file.second)
    val page = hands("share", "https://example.com/page")
    check("a page from the Share menu", phone.next(20)?.text == "https://example.com/page"); println("   " + page.second)

    // The phone goes away.
    phone.stop()
    if (!names().any { it == "Received" }) press("Pass, ")
    check("it shows that the phone is gone", sees("Not connected", 15))
    run("sh", "-c", "printf 'sent while away' | pbcopy"); sees("sent while away")
    press("Send clipboard to Note 20")
    check("what is sent now waits", sees("Waiting for Note 20")); shot("waiting")
    phone = Phone()
    check("and goes by itself", phone.next(20)?.text == "sent while away" && sees("Connected"))

    // Settings, and starting again.
    press("Settings"); check("the settings open", sees("When something arrives")); shot("settings")
    press("Copy text"); press("Back")
    phone.send("text", "x", "do not copy this"); sees("do not copy this")
    check("text is not copied when that is off", run("pbpaste").second == "sent while away")
    run("pkill", "-x", "Pass"); Thread.sleep(1000)
    phone.send("text", "x", "while the Mac app was off")
    start()
    check("it connects again after a restart", phone.link.run { until("connected", 20) { connected } })
    press("Pass, ")
    check("and has everything", sees("while the Mac app was off") && sees("IMG_2041.png"))
    press("Settings"); press("Clear received"); press("Back"); check("clearing the list", sees("Ready to receive"))
    press("Settings"); press("Forget"); check("forgetting shows a new code", sees("Scan with your phone")); shot("forgotten")
    run("pkill", "-x", "Pass")
    println(File(home, "mac/log.txt").takeIf { it.exists() }?.readLines()?.takeLast(60)?.joinToString("\n") { "   mac: $it" })
    println(if (bad == 0) "All good" else "$bad wrong")
    exitProcess(if (bad == 0) 0 else 1)
}
