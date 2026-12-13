package issuno.core

import okio.FileSystem
import okio.Path

// okio opens with fopen "wx" here, which is O_CREAT | O_EXCL: atomic.
internal actual fun createExclusive(fs: FileSystem, path: Path, text: String) {
    fs.write(path, mustCreate = true) { writeUtf8(text) }
}
