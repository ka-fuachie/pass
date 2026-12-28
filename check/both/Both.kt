package pass.link

import java.io.File
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** The phone's real connection code against the Mac's, both on one Mac. Needs nothing else on port 47811. */
private class Phone(val folder: File) : Link.Events, Outbox.Events {
    val saw = LinkedBlockingQueue<String>()
    val downloads = File(folder, "Download")
    val outbox = Outbox(File(folder, "outbox"), this)
    private val pairFile = File(folder, "paired")
    val link = Link(Identity.loadOrCreate(File(folder, "identity")), { "Test phone" },
        if (pairFile.exists()) pairFile.readLines().let { Paired(it[0], it[1]) } else null,
        Inbox({ FolderPlace { downloads } }, FolderPlace { File(folder, "images") }, true), outbox, this, { System.nanoTime() / 1_000_000 })
    init { outbox.start(); link.start() }
    override fun log(line: String) = println("   phone: $line")
    override fun changed() {}
    override fun received(item: Received) { saw += "received ${item.kind} ${item.text ?: item.files.joinToString(":") { it.name }}" }
    override fun paired(with: Paired?) { if (with == null) pairFile.delete() else pairFile.writeText(with.fingerprint + "\n" + with.name) }
    override fun pairing(end: PairingEnd) { saw += "pairing $end" }
    override fun sent(item: Outgoing) { saw += "sent ${item.label}" }
    override fun left(item: Outgoing) {}
    fun stop() { link.stop(); outbox.stop() }
}

private class Tool(program: String, folder: File) {
    val lines = LinkedBlockingQueue<String>()
    private val process = ProcessBuilder(program, folder.path).redirectErrorStream(true).start()
    init { Thread { process.inputStream.bufferedReader().forEachLine { if (it.startsWith("log\t")) println("   mac:   ${it.drop(4)}") else { println("   tool:  ${it.take(300)}"); lines += it.replace("\t", " ").trim() } } }.apply { isDaemon = true }.start() }
    fun say(vararg words: String) { process.outputStream.apply { write((words.joinToString("\t") + "\n").toByteArray()); flush() } }
    fun kill() { process.destroyForcibly().waitFor() }
}

private var bad = 0
private fun check(what: String, good: Boolean) { println((if (good) "ok   " else "FAIL ") + what); if (!good) bad++ }

private fun LinkedBlockingQueue<String>.until(what: String, seconds: Long = 15): String? {
    val end = System.nanoTime() + seconds * 1_000_000_000
    while (true) {
        val line = poll(end - System.nanoTime(), TimeUnit.NANOSECONDS) ?: return null.also { println("   never saw: $what") }
        if (line.startsWith(what)) return line
    }
}

fun main(arguments: Array<String>) {
    val folder = Files.createTempDirectory("both").toFile()
    val starts = (1..25).count { n -> Tool(arguments[0], File(folder, "start-$n").apply { mkdirs() }).run { (lines.until("ready") != null).also { kill() } } }
    check("the Mac's side starts every time, $starts of 25", starts == 25)
    if (starts < 25) File(System.getProperty("user.home"), "Library/Logs/DiagnosticReports").listFiles { file -> file.name.startsWith("tool") }?.firstOrNull()?.readLines()?.take(120)?.forEach { println("   $it") }
    val mac = File(folder, "mac").apply { mkdirs() }
    var phone = Phone(File(folder, "phone").apply { mkdirs() })
    var tool = Tool(arguments[0], mac)
    check("the Mac makes its key and starts", tool.lines.until("ready") != null)

    // Pairing by typing. A wrong code first.
    tool.say("pair")
    var code = tool.lines.until("invitation")!!.takeLast(4)
    val wrong = "%04d".format((code.toInt() + 1) % 10000)
    phone.link.openPairing()
    phone.link.pairWithCode(wrong)
    check("a wrong code is refused", phone.saw.until("pairing") == "pairing WRONG_CODE")
    val next = tool.lines.until("invitation")!!.takeLast(4)
    check("the Mac shows a new code after it", next.isNotEmpty())
    phone.link.pairWithCode(next)
    check("the right code pairs", phone.saw.until("pairing") == "pairing DONE" && tool.lines.until("paired") == "paired Test phone")
    check("the Mac connects right after", tool.lines.until("connected") != null)

    tool.say("text", "café ✓ \"quoted\"")
    check("text reaches the phone", phone.saw.until("received") == "received text café ✓ \"quoted\"")
    check("the Mac hears that it arrived", tool.lines.until("sent") != null)
    phone.outbox.add(Outgoing(kind = "link", label = "x", text = "https://example.com/?a=1&b=ü"))
    check("a link reaches the Mac", tool.lines.until("received") == "received link https://example.com/?a=1&b=ü")

    // A folder with awkward names.
    val holiday = File(folder, "Höliday 2026")
    val inside = mapOf("a b/ünï ✓.txt" to "one", ".hidden" to "two", "a b/deep/er/x" to "three", "zero" to "")
    inside.forEach { (path, text) -> File(holiday, path).apply { parentFile.mkdirs(); writeText(text) } }
    File(holiday, "nothing here").mkdirs()
    File(holiday, ".DS_Store").writeText("no")
    tool.say("files", holiday.path)
    val name = phone.saw.until("received")?.removePrefix("received folder ")
    val arrived = File(phone.downloads, name ?: "?")
    check("a folder arrives as it was", inside.all { (path, text) -> File(arrived, path).run { exists() && readText() == text } } && File(arrived, "nothing here").isDirectory && !File(arrived, ".DS_Store").exists())

    // Big files, both ways, with text in between.
    val movie = File(folder, "movie.mov")
    movie.outputStream().use { out -> val bytes = ByteArray(1_000_000) { (it * 31).toByte() }; repeat(300) { bytes[0] = it.toByte(); out.write(bytes) } }
    var began = System.nanoTime()
    tool.say("files", movie.path, File(holiday, "zero").path)
    tool.lines.until("sending 2 files")
    tool.say("text", "quick")
    check("text does not wait behind a movie", phone.saw.until("received", 60) == "received text quick")
    check("two files arrive together", phone.saw.until("received files", 60) == "received files movie.mov:zero")
    println("   ${300_000 / ((System.nanoTime() - began) / 1_000_000)} MB/s to the phone")
    check("the movie is the same", Files.mismatch(movie.toPath(), File(phone.downloads, "movie.mov").toPath()) == -1L)
    began = System.nanoTime()
    phone.outbox.add(Outgoing(kind = "files", label = "movie.mov", sources = listOf(FileSource(movie))))
    check("a movie reaches the Mac", tool.lines.until("received files", 60)?.endsWith("Downloads/movie.mov") == true)
    println("   ${300_000 / ((System.nanoTime() - began) / 1_000_000)} MB/s to the Mac")
    check("and is the same there", Files.mismatch(movie.toPath(), File(mac, "Downloads/movie.mov").toPath()) == -1L)

    // The connection goes in the middle of a file.
    phone.saw.clear(); tool.lines.clear()
    tool.say("files", movie.path)
    tool.lines.until("sending")
    phone.stop()
    check("a cut-off file waits", tool.lines.until("waiting movie.mov") != null)
    Thread.sleep(300)
    check("and leaves nothing behind", phone.downloads.list()!!.none { it.startsWith(".pass") })
    tool.say("text", "written while away")
    phone = Phone(phone.folder)
    check("text sent while away arrives by itself", phone.saw.until("received text") == "received text written while away")
    check("the movie arrives by itself", phone.saw.until("received files", 60) == "received files movie (1).mov")

    // The other way around: the Mac goes away and starts again.
    tool.kill()
    phone.outbox.add(Outgoing(kind = "text", label = "for later", text = "for later"))
    tool = Tool(arguments[0], mac)
    check("the Mac remembers the phone", tool.lines.until("connected") != null)
    check("and gets what was waiting", tool.lines.until("received") == "received text for later")

    // Cancel.
    tool.say("files", movie.path); tool.lines.until("sending"); Thread.sleep(50); tool.say("cancel")
    check("cancelling a send", tool.lines.until("dropped") != null)
    phone.outbox.add(Outgoing(kind = "files", label = "movie.mov", sources = listOf(FileSource(movie))))
    tool.lines.until("incoming"); tool.say("cancel")
    var tries = 0
    while (phone.outbox.items().firstOrNull()?.state != SendState.FAILED && tries++ < 100) Thread.sleep(50)
    check("the Mac can stop what is arriving", phone.outbox.items().single().run { state == SendState.FAILED && why == "cancelled" })
    check("nothing is left on the Mac", File(mac, "Downloads").list()!!.none { it.startsWith(".pass") })
    tool.say("text", "still here")
    check("and everything still works", phone.saw.until("received text") == "received text still here")

    // A stranger's Mac.
    val stranger = Tool(arguments[0], File(folder, "stranger").apply { mkdirs(); File(this, "paired.json").writeText("""{"fingerprint":"${"0".repeat(64)}","name":"x"}""") })
    stranger.lines.until("ready")
    check("another Mac does not get in", stranger.lines.until("connected", 4) == null && phone.link.connected)
    stranger.kill()

    // Forget, then pair again with the QR code.
    tool.say("forget"); tool.lines.until("unpaired")
    phone.link.forget()
    tool.lines.clear(); phone.saw.clear()
    tool.say("pair")
    val qr = tool.lines.until("invitation")!!.split(" ")[1]
    phone.link.openPairing()
    phone.link.pairWithSecret(Pairing.secretOf(qr)!!)
    check("scanning pairs", phone.saw.until("pairing") == "pairing DONE" && tool.lines.until("connected") != null)
    tool.kill(); phone.stop()
    folder.deleteRecursively()
    println(if (bad == 0) "All good" else "$bad wrong")
    exitProcess(if (bad == 0) 0 else 1)
}
