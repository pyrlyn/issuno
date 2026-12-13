package issuno.core

import okio.FileSystem
import okio.Path

// okio's Windows file system handles wide-character paths; not measured on Windows yet.
internal actual fun listItemFiles(fs: FileSystem, dir: Path): List<ItemFile> = okioListItemFiles(fs, dir)
