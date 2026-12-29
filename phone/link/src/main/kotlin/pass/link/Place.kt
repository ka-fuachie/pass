package pass.link

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/** A folder that things are saved in. On Android, not every one of them is made of files that an app may open by path. */
interface Place {
    val space: Long
    /** Somewhere hidden in it, for what is not complete yet. */
    @Throws(IOException::class) fun start(id: String): Half
    /** Removes what a crash left behind. */
    fun tidy()
}

interface Half {
    @Throws(IOException::class) fun folder(path: String)
    @Throws(IOException::class) fun file(path: String): OutputStream
    /** Moves it all to where it can be seen, each under a name that is still free. Paths that start with the same folder stay together. */
    @Throws(IOException::class) fun keep(): List<Saved>
    fun drop()
}

/** [where] is a path, or an address that starts with content: */
class Saved(val name: String, val where: String)

class FolderPlace(private val folder: () -> File) : Place {
    override val space get() = folder().run { mkdirs(); usableSpace }

    override fun tidy() { folder().listFiles { file -> file.name.startsWith(HALF) }?.forEach { it.deleteRecursively() } }

    override fun start(id: String): Half {
        val target = folder()
        val half = File(target, HALF + id)
        half.deleteRecursively()
        if (!half.mkdirs()) throw IOException("could not make $half")
        return object : Half {
            private val names = linkedSetOf<String>()

            override fun folder(path: String) { File(half, path).mkdirs(); names += path.substringBefore('/') }

            override fun file(path: String): OutputStream {
                val file = File(half, path)
                file.parentFile?.mkdirs()
                if (file.exists()) throw IOException("$path came twice")
                names += path.substringBefore('/')
                return FileOutputStream(file)
            }

            // A folder arrives as paths that all start with its name. Loose files each get their own place.
            override fun keep(): List<Saved> = names.map { name ->
                val free = File(target, free(name, File(half, name).isDirectory) { File(target, it).exists() })
                if (!File(half, name).renameTo(free)) throw IOException("could not move $name")
                Saved(free.name, free.path)
            }.also { half.deleteRecursively() }

            override fun drop() { half.deleteRecursively() }
        }
    }

    companion object {
        const val HALF = ".pass-"

        /** "demo.mov", then "demo (1).mov", like a browser does. */
        fun free(name: String, folder: Boolean, taken: (String) -> Boolean): String {
            if (!taken(name)) return name
            val dot = if (folder) -1 else name.lastIndexOf('.')
            val (stem, end) = if (dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
            return generateSequence(1) { it + 1 }.map { "$stem ($it)$end" }.first { !taken(it) }
        }
    }
}
