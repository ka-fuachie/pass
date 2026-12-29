package pass.link

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.system.exitProcess
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/*
 * Uses the app on an Android emulator the way a person does, with a pretend Mac on the other end, and takes pictures.
 * Things are pressed by the name a screen reader says. Run it with check/phone/run.sh, after
 * phone/gradlew -p phone -Pabi=x86_64 -Ptryout :app:assembleRelease
 */

private const val APP = "dev.fuachie.pass"
private val shots = File("shots").apply { mkdirs() }
private var bad = 0

private fun check(what: String, good: Boolean) { println((if (good) "ok   " else "FAIL ") + what); if (!good) { bad++; shot("fail-$bad") } }

private fun run(vararg command: String, seconds: Long = 60): String {
    val process = ProcessBuilder(*command).redirectErrorStream(true).start()
    val said = StringBuilder()
    val reader = Thread { process.inputStream.bufferedReader().forEachLine { said.appendLine(it) } }.apply { start() }
    if (!process.waitFor(seconds, TimeUnit.SECONDS)) process.destroyForcibly()
    reader.join(2000)
    return said.toString().trim()
}

private fun shell(command: String) = run("adb", "shell", command)

private var number = 0
private fun shot(name: String) {
    val file = File(shots, "%02d-%s.png".format(++number, name))
    ProcessBuilder("adb", "exec-out", "screencap", "-p").redirectOutput(file).start().waitFor(30, TimeUnit.SECONDS)
}

/** Films the screen until [end], for three minutes at most. Not into a folder that can be seen, or the folder picker would load it again and again. */
private class Film(private val name: String) {
    private val process = ProcessBuilder("adb", "shell", "screenrecord", "--time-limit", "175", "--size", "540x1200", "--bit-rate", "3000000", "/data/local/tmp/$name.mp4").redirectErrorStream(true).start()
    init { Thread.sleep(700) }
    fun end() {
        Thread.sleep(1200)
        shell("pkill -INT screenrecord")
        process.waitFor(10, TimeUnit.SECONDS)
        run("adb", "pull", "/data/local/tmp/$name.mp4", File(shots, "$name.mp4").path)
        shell("rm -f /data/local/tmp/$name.mp4")
    }
}

private class Node(val names: List<String>, val x: Int, val y: Int, val enabled: Boolean)

private fun screen(): List<Node> {
    repeat(4) {
        val xml = shell("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml; rm -f /sdcard/ui.xml")
        val nodes = Regex("<node [^>]*>").findAll(xml).map { match ->
            fun field(name: String) = Regex(" $name=\"([^\"]*)\"").find(match.value)?.groupValues?.get(1).orEmpty()
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&#10;", "\n")
            val (a, b, c, d) = Regex("\\d+").findAll(field("bounds")).map { it.value.toInt() }.toList().let { if (it.size == 4) it else listOf(0, 0, 0, 0) }
            Node(listOf(field("text"), field("content-desc")).filter { it.isNotEmpty() }, (a + c) / 2, (b + d) / 2, field("enabled") == "true")
        }.toList()
        // The emulator is slow, and Android then asks whether to wait for one of its own apps.
        val wait = nodes.find { "Wait" in it.names }
        if (wait != null && nodes.any { node -> node.names.any { "isn't responding" in it && "Pass" !in it } }) { shell("input tap ${wait.x} ${wait.y}"); Thread.sleep(1000); return@repeat }
        if (nodes.isNotEmpty()) return nodes
        Thread.sleep(500)
    }
    return emptyList()
}

private fun find(name: String) = screen().let { all -> all.firstOrNull { node -> node.names.any { it.equals(name, ignoreCase = true) } } ?: all.firstOrNull { node -> node.names.any { it.startsWith("$name,") } } }

private fun until(what: String, seconds: Int = 15, test: () -> Boolean): Boolean {
    val end = System.nanoTime() + seconds * 1_000_000_000L
    while (System.nanoTime() < end) { if (test()) return true; Thread.sleep(300) }
    println("   never: $what")
    return false
}

private fun sees(name: String, seconds: Int = 15) = until("\"$name\"", seconds) { screen().any { node -> node.names.any { name in it } } }
    .also { if (!it) println("   there is: " + screen().flatMap { node -> node.names }.distinct().joinToString(" | ")) }

private fun press(name: String, seconds: Int = 15): Boolean {
    var node: Node? = null
    until("\"$name\" to press", seconds) { node = find(name); node != null }
    val at = node ?: return false.also { println("   there is: " + screen().flatMap { n -> n.names }.distinct().joinToString(" | ")); check("press $name", false) }
    shell("input tap ${at.x} ${at.y}")
    return true
}

/** Presses it until it is gone. A question of Android can still be moving when it is first there. */
private fun answer(name: String) { repeat(4) { if (!press(name)) return; if (until("$name goes", 3) { find(name) == null }) return } }

/** A notification hangs over the top of the screen for a while, and would take the taps. */
private fun quiet() { until("the notification goes", 12) { "mHeadsUp=true" !in shell("dumpsys notification") && screen().none { node -> node.names.any { it == "Pass" } && node.y < 300 } } }

/** Presses it until that shows what it should. Right after a restart the phone does not hear every tap. */
private fun go(name: String, shows: String) { repeat(4) { if (find(shows) != null) return; press(name); if (sees(shows, 6)) return } }

private fun type(code: String) = shell("input text $code")

/** Copies something in another app, the way a person does. */
private fun copy(text: String) {
    shell("am start -a android.settings.APP_SEARCH_SETTINGS"); Thread.sleep(3000)
    shell("input text '${text.replace(" ", "%s")}'"); Thread.sleep(800)
    shell("input keycombination 113 29"); Thread.sleep(300); shell("input keycombination 113 31"); Thread.sleep(800)
    home()
}

/** Shares a screenshot from the picture of it that Android shows in the corner, which opens the real share sheet. */
private fun shareScreenshot(): Boolean {
    for ((x, y) in listOf(340 to 2230, 340 to 2160, 400 to 2280, 340 to 2090)) {
        home(); shell("input keyevent SYSRQ"); Thread.sleep(2500); shot("screenshot")
        shell("input tap $x $y")
        if (until("the share sheet", 8) { "Chooser" in front() || "resolver" in front().lowercase() }) return true
        println("   in front: " + front())
    }
    return false
}

private fun night(on: Boolean) { shell("cmd uimode night ${if (on) "yes" else "no"}"); Thread.sleep(6000) }

/** The Mac's side, as docs/protocol.md has it. */
private class Mac(val identity: Identity) {
    private val socket: SSLSocket
    private val out: DataOutputStream
    val phoneFingerprint: String
    val heard = LinkedBlockingQueue<Message>()
    @Volatile var open = true

    init {
        val any = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val tls = SSLContext.getInstance("TLSv1.3").apply { init(identity.keyManagers(), arrayOf(any), SecureRandom()) }
        socket = tls.socketFactory.createSocket(Socket("127.0.0.1", Wire.PORT), "127.0.0.1", Wire.PORT, true) as SSLSocket
        socket.soTimeout = 8000
        socket.startHandshake()
        phoneFingerprint = Identity.fingerprint(socket.session.peerCertificates[0] as X509Certificate)
        out = DataOutputStream(socket.outputStream.buffered())
        val input = DataInputStream(socket.inputStream.buffered())
        fun read(): Message { val type = input.readUnsignedByte().toChar(); return Message(type, ByteArray(input.readInt()).also { input.readFully(it) }) }
        require(read().type == 'H') // Only a phone that lets this Mac in says hello.
        socket.soTimeout = 0
        send('H', "version" to 1, "name" to "MacBook")
        Thread { try { while (true) read().let { if (it.type != 'Q') heard += it } } catch (e: Exception) { open = false } }.apply { isDaemon = true }.start()
        Thread { while (open) { try { synchronized(out) { out.write(Message('P', byteArrayOf(0))) } } catch (e: Exception) { open = false }; Thread.sleep(5000) } }.apply { isDaemon = true }.start()
    }

    fun send(type: Char, vararg fields: Pair<String, Any?>) = synchronized(out) { out.write(Message(type, json(*fields))) }
    fun data(bytes: ByteArray, length: Int = bytes.size) = synchronized(out) { out.write(Message('D', bytes, length)) }
    fun expect(type: Char, seconds: Long = 15): Message? {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (true) { val m = heard.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS) ?: return null; if (m.type == type) return m }
    }
    fun close() { open = false; try { socket.close() } catch (e: Exception) { } }

    fun code(code: String): Boolean {
        for (i in code.indices) {
            val theirs = expect('K', 60)?.json?.text("commit") ?: return false
            val nonce = Pairing.nonce()
            send('K', "place" to i, "commit" to Pairing.commitment(nonce, "mac", i, code[i], identity.fingerprint, phoneFingerprint))
            val shown = unhex(expect('K')?.json?.text("nonce") ?: return false)
            if (theirs != Pairing.commitment(shown, "phone", i, code[i], identity.fingerprint, phoneFingerprint)) { send('K', "no" to true); return false }
            send('K', "place" to i, "nonce" to hex(nonce))
        }
        return expect('K')?.json?.text("saved") != null
    }

    fun text(text: String, kind: String = "text"): Boolean { val id = "t" + System.nanoTime(); send('T', "id" to id, "kind" to kind, "text" to text); return expect('A')?.json?.text("id") == id }

    fun files(kind: String, name: String, files: Map<String, ByteArray>, pause: (() -> Unit)? = null): Boolean {
        val id = "f" + System.nanoTime(); val total = files.values.sumOf { it.size }
        send('O', "id" to id, "kind" to kind, "name" to name, "count" to files.size, "size" to total)
        expect('G') ?: return false
        var done = 0; var paused = false
        for ((path, bytes) in files) {
            send('F', "path" to path, "size" to bytes.size)
            for (at in bytes.indices step Wire.CHUNK) {
                val piece = bytes.copyOfRange(at, minOf(bytes.size, at + Wire.CHUNK)); data(piece); done += piece.size
                if (pause != null && !paused && done > total / 2) { paused = true; pause() }
            }
            synchronized(out) { out.write(Message('E', ByteArray(0))) }
        }
        send('Z', "id" to id)
        return expect('A', 60)?.json?.text("id") == id
    }

    /** Takes what the phone sends, and answers like the Mac does. */
    fun take(): Pair<String, ByteArray>? {
        val first = expectAny("TO") ?: return null
        val id = first.json.text("id")
        if (first.type == 'T') { send('A', "id" to id); return "${first.json.text("kind")} ${first.json.text("text")}" to ByteArray(0) }
        send('G', "id" to id)
        val bytes = java.io.ByteArrayOutputStream(); val names = mutableListOf<String>()
        while (true) {
            val m = heard.poll(30, TimeUnit.SECONDS) ?: return null
            when (m.type) { 'F' -> names += m.json.text("path")!!; 'D' -> bytes.write(m.body, 0, m.length); 'Z' -> { send('A', "id" to id); return "${first.json.text("kind")} ${names.joinToString(":")}" to bytes.toByteArray() }; 'X' -> return null }
        }
    }
    private fun expectAny(types: String): Message? { while (true) { val m = heard.poll(20, TimeUnit.SECONDS) ?: return null; if (m.type in types) return m } }
}

private fun dial(identity: Identity, seconds: Int = 20): Mac? {
    var mac: Mac? = null
    until("the phone answers", seconds) { mac = try { Mac(identity) } catch (e: Exception) { null }; mac != null }
    return mac
}

private fun notices() = shell("dumpsys notification --noredact").let { said -> Regex("android\\.(title|text)=String \\(([^\\n]*)\\)").findAll(said).map { it.groupValues[2] }.toList() }

private fun home() { shell("input keyevent HOME"); Thread.sleep(800) }
private fun front() = shell("dumpsys activity activities | grep -m1 -E 'topResumedActivity|ResumedActivity'")
private fun open() { shell("am start -n $APP/pass.MainActivity"); Thread.sleep(1200) }

fun main() {
    val apk = "phone/app/build/outputs/apk/release/app-release.apk"
    // Also when the check itself falls over.
    Runtime.getRuntime().addShutdownHook(Thread {
        println(run("adb", "logcat", "-d", "-b", "crash").lines().takeLast(60).joinToString("\n") { "   crash: $it" })
        File(shots, "log.txt").writeText(run("adb", "logcat", "-d", "-s", "Pass:V", "AndroidRuntime:E"))
    })
    println(run("adb", "install", "-r", apk, seconds = 180))
    run("adb", "root"); run("adb", "wait-for-device")
    run("adb", "forward", "tcp:${Wire.PORT}", "tcp:${Wire.PORT}")
    shell("settings put global device_name 'Note 20'; settings put system screen_off_timeout 1800000; svc power stayon true; settings put secure show_ime_with_hard_keyboard 1")
    // The owner's phone has a low status bar and is dark.
    shell("cmd overlay enable --user 0 com.android.internal.display.cutout.emulation.noCutout; cmd uimode night yes"); Thread.sleep(3000)
    val mine = Identity.loadOrCreate(File.createTempFile("pass", "key").apply { delete() })

    // First run.
    var film = Film("pairing")
    open()
    check("asks for the camera first", sees("take pictures", 30) || sees("While using the app", 3))
    press("While using the app")
    check("shows the scanner", sees("Scan the code on your Mac"))
    Thread.sleep(6000); shot("scan")
    press("Type the code")
    check("shows the code page", sees("It’s under the QR code on your Mac."))
    check("and the phone's keyboard by itself", until("the keyboard", 8) { "mInputShown=true" in shell("dumpsys input_method") })
    var mac = dial(mine)!!
    var paired = false
    val wrong = Thread { mac.code("4827") }.apply { start() }
    type("48"); shot("code"); type("28")
    check("says that a code is wrong", sees("Your Mac shows a new one now."))
    shot("code-wrong"); wrong.join(5000); mac.close()
    night(false); shot("code-light"); night(true); sees("Type the code")
    mac = dial(mine)!!
    val right = Thread { paired = mac.code("1593") }.apply { start() }
    type("1593"); right.join(20000)
    check("the right code pairs", paired)
    check("asks for notifications", sees("send you notifications")); shot("ask-notifications"); answer("Allow")
    check("explains the background permission", sees("Let Pass run in the background")); shot("ask-background")
    press("Continue"); check("Android asks", sees("Let app always run in background?") || sees("background", 3)); answer("Allow")
    File(shots, "asked.txt").writeText(shell("logcat -d -v time | grep -iE 'GrantPermission|permissioncontroller|ActivityTaskManager|WindowManager|InputMethodManagerService|dev.fuachie.pass' | tail -400"))
    check("shows the Mac and that it is connected", sees("MacBook") && sees("Connected"))
    check("shows the empty list", sees("Ready to receive")); shot("home-empty")
    film.end()

    // Arriving while the app is open.
    film = Film("arriving")
    check("text arrives", mac.text("Order number 88214"))
    check("and shows", sees("Order number 88214"))
    check("and is not offered to send back", find("Clipboard") == null)
    val pdf = ByteArray(210_000) { (it * 7).toByte() }
    check("a file arrives", mac.files("files", "boarding-pass.pdf", mapOf("boarding-pass.pdf" to pdf)))
    check("a link arrives", mac.text("https://caniuse.com", "link"))
    check("an image to paste arrives", mac.files("image", "Image", mapOf("Image.png" to File("check/phone/picture.png").readBytes())))
    Thread.sleep(1500); shot("home-list")
    night(false); shot("home-light"); night(true); sees("Order number 88214")
    check("the file is the same", shell("sha256sum /sdcard/Download/boarding-pass.pdf").startsWith(hex(MessageDigest.getInstance("SHA-256").digest(pdf))))
    check("the image is not offered to send back", find("Clipboard") == null)

    // Arriving while it is closed.
    home()
    check("text arrives in the background", mac.text("git rebase -i HEAD~3") && until("notification") { "Copied, ready to paste" in notices() })
    Thread.sleep(700); shot("notice-text")
    check("a link arrives in the background", mac.text("https://vite.dev/guide", "link") && until("notification") { "Link from MacBook" in notices() })
    Thread.sleep(700); shot("notice-link")
    val holiday = mapOf("Höliday/a.txt" to "one".toByteArray(), "Höliday/in/.hidden" to "two".toByteArray(), "Höliday/in/what?.txt" to "three".toByteArray())
    check("a folder arrives in the background", mac.files("folder", "Höliday", holiday) && until("notification") { "Saved to Downloads" in notices() })
    check("with everything in it", shell("cat '/sdcard/Download/Höliday/a.txt' '/sdcard/Download/Höliday/in/.hidden' '/sdcard/Download/Höliday/in/what_.txt'") == "onetwothree")
    val movie = ByteArray(40_000_000) { (it / 1000).toByte() }
    check("a movie arrives", mac.files("files", "demo.mov", mapOf("demo.mov" to movie)) { until("progress", 5) { notices().any { it.startsWith("Receiving demo.mov") } }; shell("cmd statusbar expand-notifications"); Thread.sleep(1500); shot("notice-receiving") })
    check("and nothing half is left", shell("ls -a /sdcard/Download").lines().none { it.startsWith(".pass") })
    shell("cmd statusbar expand-notifications"); Thread.sleep(1200); shot("shade"); shell("cmd statusbar collapse")
    film.end()

    // Both ways at once, and leaving the list in between.
    film = Film("both")
    open()
    val media = shell("content query --uri content://media/external/downloads --projection _id --where \"_display_name='boarding-pass.pdf'\"").substringAfter("_id=", "").takeWhile { it.isDigit() }
    val share = "am start -a android.intent.action.SEND -t application/pdf --eu android.intent.extra.STREAM content://media/external/downloads/$media --grant-read-uri-permission -n $APP/pass.ShareActivity"
    var going: String? = null
    check("one arrives while another one goes", mac.files("files", "holiday.zip", mapOf("holiday.zip" to movie)) {
        shell(share); going = mac.expect('O')?.json?.text("id"); open()
        check("the one that goes shows", sees("boarding-pass.pdf")); check("and the one that comes", sees("holiday.zip")); shot("both-ways")
        night(false); shot("both-ways-light"); night(true)
        press("Settings"); sees("Save files to"); Thread.sleep(1000); press("Back"); Thread.sleep(150); shot("both-ways-back")
    })
    mac.send('N', "id" to going, "why" to "cancelled"); sees("Stopped on the Mac"); press("Remove")
    Thread.sleep(1000); shot("both-ways-after")
    film.end()

    // Into another folder.
    film = Film("folder")
    shell("mkdir -p '/sdcard/From Mac'")
    press("Settings"); press("Save files to"); sees("Another folder"); shot("folder-menu"); press("Another folder"); Thread.sleep(3000); shot("folder-picker")
    if (!sees("From Mac", 40)) { press("Show roots"); Thread.sleep(1000); screen().firstOrNull { node -> node.names.any { "gphone" in it || it == "Note 20" } }?.let { shell("input tap ${it.x} ${it.y}") }; Thread.sleep(1500) }
    // Android's file app is slow here, and often says nothing about what is on its screen.
    press("From Mac", 120); Thread.sleep(2500)
    press("Use this folder", 120); Thread.sleep(1500)
    press("Allow", 120)
    check("the chosen folder shows in the settings", sees("From Mac")); shot("folder-chosen")
    check("a file goes there", mac.files("files", "notes.pdf", mapOf("notes.pdf" to pdf)))
    check("and is the same", shell("sha256sum '/sdcard/From Mac/notes.pdf'").startsWith(hex(MessageDigest.getInstance("SHA-256").digest(pdf))))
    check("the same name gets a number", mac.files("files", "notes.pdf", mapOf("notes.pdf" to pdf)) && "notes (1).pdf" in shell("ls '/sdcard/From Mac'"))
    check("a folder goes there", mac.files("folder", "Höliday", holiday) && shell("cat '/sdcard/From Mac/Höliday/a.txt' '/sdcard/From Mac/Höliday/in/.hidden' '/sdcard/From Mac/Höliday/in/what_.txt'") == "onetwothree")
    check("a picture goes there", mac.files("files", "sunset.png", mapOf("sunset.png" to File("check/phone/picture.png").readBytes())))
    check("nothing half is left there", shell("ls -a '/sdcard/From Mac'").lines().none { it.startsWith(".pass") })
    home()
    check("the notification says the folder", mac.files("files", "second.pdf", mapOf("second.pdf" to pdf)) && until("notification") { "Saved to From Mac" in notices() })
    shell("cmd statusbar expand-notifications"); Thread.sleep(1200); shell("cmd statusbar collapse"); Thread.sleep(1500); quiet()
    open(); press("Back"); check("they are in the list", sees("sunset.png")); Thread.sleep(1500); shot("folder-list")
    shell("rm -r '/sdcard/From Mac'")
    check("without the folder they go to Downloads again", mac.files("files", "third.pdf", mapOf("third.pdf" to pdf)) && "third.pdf" in shell("ls /sdcard/Download"))
    home()
    film.end()

    // Links to a site that has its own app here. Android does not let Pass see that app.
    film = Film("links")
    check("a link arrives for the YouTube app", mac.text("https://www.youtube.com/watch?v=aqz-KE-bpKQ", "link") && until("notification") { "Link from MacBook" in notices() })
    open(); press("youtube.com/watch?v=aqz-KE-bpKQ")
    check("the row opens it", until("another app", 10) { APP !in front() }); println("   in front: " + front()); shot("link-row")
    home(); quiet()
    // Another one, and pressed while it hangs over the screen. Later it is folded into a group.
    mac.text("https://www.youtube.com/watch?v=YE7VzlLtp-4", "link"); Thread.sleep(2200)
    shell("input tap 400 270"); Thread.sleep(4000) // It is not on the list of what is on the screen.
    check("so does its notification", APP !in front() && "launcher" !in front().lowercase()); println("   in front: " + front()); shot("link-notice"); home(); quiet()
    film.end()

    // Sending.
    film = Film("sending")
    check("shared text reaches the Mac", run { shell("am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'Pick up the parcel before 5' -n $APP/pass.ShareActivity"); mac.take()?.first == "text Pick up the parcel before 5" })
    Thread.sleep(300); shot("sent")
    check("a shared page goes as a link", run { shell("am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'https://example.com/x?y=1' -n $APP/pass.ShareActivity"); mac.take()?.first == "link https://example.com/x?y=1" })
    check("Android knows the saved file", media.isNotEmpty())
    check("a shared file reaches the Mac", run { shell("am start -a android.intent.action.SEND -t application/pdf --eu android.intent.extra.STREAM content://media/external/downloads/$media --grant-read-uri-permission -n $APP/pass.ShareActivity"); mac.take()?.let { it.first == "files boarding-pass.pdf" && it.second.contentEquals(pdf) } == true })
    check("Android's share sheet opens", shareScreenshot())
    check("the Mac is in it", sees("MacBook")); Thread.sleep(1500); shot("share-sheet")
    check("pressing it there sends the screenshot", run { press("MacBook"); mac.take()?.first?.startsWith("files Screenshot") == true })
    home()
    check("text arrives to send back", mac.text("git rebase -i HEAD~3"))
    // Only a few tiles, so that all of them are on the first page.
    shell("settings put secure sysui_qs_tiles 'custom($APP/pass.SendTile),internet,bt,flashlight'"); Thread.sleep(3000)
    shell("cmd statusbar expand-settings"); sees("Send clipboard"); Thread.sleep(1500); shot("tile")
    check("the quick settings tile sends the clipboard", run { press("Send clipboard"); mac.take()?.first == "text git rebase -i HEAD~3" })
    Thread.sleep(300); shot("tile-sent"); shell("cmd statusbar collapse"); Thread.sleep(700)
    copy("npm create vite")
    open()
    check("what was copied here is offered", sees("npm create vite")); shot("clipboard")
    check("the clipboard line sends", run { press("Send clipboard to MacBook"); mac.take()?.first == "text npm create vite" })

    film.end()

    // The connection goes.
    film = Film("waiting")
    mac.close()
    check("a lost connection shows after a while", sees("Not connected", 20))
    press("Send clipboard to MacBook")
    check("what is sent now waits", sees("Waiting for MacBook")); shot("waiting")
    mac = dial(mine)!!
    check("and goes by itself", mac.take()?.first == "text npm create vite" && sees("Connected"))
    check("a full Mac shows as a problem", run {
        shell("am start -a android.intent.action.SEND -t application/pdf --eu android.intent.extra.STREAM content://media/external/downloads/$media --grant-read-uri-permission -n $APP/pass.ShareActivity")
        val id = mac.expect('O')?.json?.text("id"); mac.send('N', "id" to id, "why" to "space"); open(); sees("No space on the Mac")
    }); shot("failed")
    press("Retry"); check("trying again", mac.take()?.first == "files boarding-pass.pdf")
    Thread.sleep(1500); shot("home")
    film.end()

    // Rows and settings.
    press("Settings"); check("settings open", sees("Save files to")); shot("settings")
    night(false); shot("settings-light"); night(true); sees("Save files to")
    check("nothing is missing", screen().none { node -> node.names.any { it == "Needs your attention" } })
    press("Back")

    // Locked, asleep, restarted.
    home(); shell("input keyevent SLEEP"); shell("dumpsys battery unplug; dumpsys deviceidle force-idle"); Thread.sleep(3000)
    check("text arrives while the phone sleeps", mac.text("while asleep"))
    mac.close(); Thread.sleep(2000)
    mac = dial(mine)!!
    check("a new connection while it sleeps", mac.text("still asleep"))
    shell("dumpsys deviceidle unforce; dumpsys battery reset; input keyevent WAKEUP; wm dismiss-keyguard")
    shell("am crash $APP"); Thread.sleep(1500); mac.close()
    val back = dial(mine, 60)
    check("it comes back after a crash by itself", back?.text("after a crash") == true)
    if (back != null) mac = back
    mac.close()
    run("adb", "reboot"); run("adb", "wait-for-device", seconds = 200)
    until("the phone starts", 200) { shell("getprop sys.boot_completed") == "1" }
    run("adb", "forward", "tcp:${Wire.PORT}", "tcp:${Wire.PORT}")
    val again = dial(mine, 120)
    check("it listens after the phone restarts", again?.text("after a restart") == true)
    if (again != null) mac = again

    shell("input keyevent WAKEUP; wm dismiss-keyguard")
    open(); go("Settings", "Save files to"); press("Clear received"); press("Back")
    check("clearing the list", sees("Ready to receive"))
    go("Settings", "Save files to"); press("Forget")
    check("forgetting goes back to scanning", sees("Scan the code on your Mac"))
    check("and hangs up", until("closed") { !mac.open })
    home()
    check("a Mac cannot pair while the app is closed", until("refused") { try { Mac(mine).close(); false } catch (e: Exception) { true } })
    val crashes = run("adb", "logcat", "-d", "-b", "crash").lines().count { "Process: $APP" in it }
    check("Pass never crashed by itself", crashes == 0)
    println(if (bad == 0) "All good" else "$bad wrong")
    exitProcess(if (bad == 0) 0 else 1)
}
