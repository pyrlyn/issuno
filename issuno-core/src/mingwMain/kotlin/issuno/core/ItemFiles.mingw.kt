package issuno.core

import okio.FileSystem
import okio.Path

// okio's Windows file system handles wide-character paths; not measured on Windows yet.
internal actual fun listItemFiles(fs: FileSystem, dir: Path): List<ItemFile> {
    if (!fs.exists(dir)) return emptyList()
    return fs.list(dir).mapNotNull { p ->
        if (!p.name.endsWith(".md")) return@mapNotNull null
        val meta = fs.metadataOrNull(p) ?: return@mapNotNull null
        if (!meta.isRegularFile || meta.symlinkTarget != null) return@mapNotNull null
        ItemFile(dir, p.name, meta.lastModifiedAtMillis ?: 0L, meta.size ?: -1L)
    }
}
