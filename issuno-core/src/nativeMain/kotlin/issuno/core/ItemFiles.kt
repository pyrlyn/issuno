package issuno.core

import okio.FileSystem
import okio.Path

/** One regular `.md` file found in an item directory, with the metadata the index refresh compares. */
class ItemFile(private val dir: Path, val name: String, val mtimeMillis: Long, val size: Long) {
    /** Built on demand: most queries only compare metadata, and an okio path costs microseconds per file. */
    val path: Path get() = dir / name
}

/**
 * Regular `.md` files directly in [dir] (no symlinks, no subdirectories), in any order; empty when [dir]
 * does not exist. Every query lists the whole project, so this is on the hot path (SPEC 4.15).
 */
internal expect fun listItemFiles(fs: FileSystem, dir: Path): List<ItemFile>

/** The portable listing through okio: Windows, and any file system other than the real one (tests, wrappers). */
internal fun okioListItemFiles(fs: FileSystem, dir: Path): List<ItemFile> {
    if (!fs.exists(dir)) return emptyList()
    return fs.list(dir).mapNotNull { p ->
        if (!p.name.endsWith(".md")) return@mapNotNull null
        val meta = fs.metadataOrNull(p) ?: return@mapNotNull null
        if (!meta.isRegularFile || meta.symlinkTarget != null) return@mapNotNull null
        ItemFile(dir, p.name, meta.lastModifiedAtMillis ?: 0L, meta.size ?: -1L)
    }
}
