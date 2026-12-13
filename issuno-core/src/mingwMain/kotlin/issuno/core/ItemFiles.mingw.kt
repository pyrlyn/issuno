package issuno.core

import okio.FileSystem
import okio.IOException
import okio.Path

// okio's Windows file system handles wide-character paths; not measured on Windows yet.
internal actual fun listItemFiles(fs: FileSystem, dir: Path): List<ItemFile> {
    if (!fs.exists(dir)) return emptyList()
    val paths = try {
        fs.list(dir)
    } catch (e: IOException) {
        itemScanFailed(dir.toString(), e.message ?: "directory listing failed")
    }
    return paths.mapNotNull { p ->
        if (!p.name.endsWith(".md")) return@mapNotNull null
        val meta = fs.metadataOrNull(p) ?: return@mapNotNull null
        if (!meta.isRegularFile || meta.symlinkTarget != null) return@mapNotNull null
        ItemFile(dir, p.name, meta.lastModifiedAtMillis ?: 0L, meta.size ?: -1L)
    }
}
