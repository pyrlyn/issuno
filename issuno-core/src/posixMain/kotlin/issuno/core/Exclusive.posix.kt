package issuno.core

import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import okio.IOException
import okio.Path
import platform.posix.EEXIST
import platform.posix.posix_errno
import platform.posix.fclose
import platform.posix.fopen

@OptIn(ExperimentalForeignApi::class)
internal actual fun tryCreateLock(fs: FileSystem, path: Path): Boolean {
    if (fs !== FileSystem.SYSTEM) return tryCreateWrappedLock(fs, path)
    // "wx" uses O_CREAT | O_EXCL. The path itself owns the lock: write no payload.
    val handle = fopen(path.toString(), "wx")
    if (handle == null) {
        val error = posix_errno()
        if (error == EEXIST) return false
        throw IOException("cannot create $path: POSIX error $error")
    }
    fclose(handle)
    return true
}

internal actual fun atomicReplace(fs: FileSystem, source: Path, target: Path) {
    fs.atomicMove(source, target)
}
