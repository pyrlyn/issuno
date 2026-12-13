package issuno.core

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import okio.FileSystem
import okio.Path
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.closedir
import platform.posix.lstat
import platform.posix.opendir
import platform.posix.readdir
import platform.posix.stat

// readdir and lstat on plain strings: okio's list() plus metadata built an okio Path per file, which
// was most of the 150 ms spent listing 10,000 items.
internal actual fun listItemFiles(fs: FileSystem, dir: Path): List<ItemFile> = memScoped {
    if (fs !== FileSystem.SYSTEM) return okioListItemFiles(fs, dir)
    val base = dir.toString()
    val handle = opendir(base) ?: return emptyList()
    try {
        val st = alloc<stat>()
        val out = ArrayList<ItemFile>()
        while (true) {
            val entry = readdir(handle) ?: break
            val name = entry.pointed.d_name.toKString()
            if (!name.endsWith(".md")) continue
            if (lstat("$base/$name", st.ptr) != 0) continue
            if ((st.st_mode.toInt() and S_IFMT) != S_IFREG) continue
            out += ItemFile(dir, name, mtimeMillis(st), st.st_size)
        }
        out
    } finally {
        closedir(handle)
    }
}

internal expect fun mtimeMillis(st: stat): Long
