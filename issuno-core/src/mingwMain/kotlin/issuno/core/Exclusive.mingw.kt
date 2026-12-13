package issuno.core

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.convert
import okio.FileSystem
import okio.IOException
import okio.Path
import platform.windows.CREATE_NEW
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.ERROR_ALREADY_EXISTS
import platform.windows.ERROR_FILE_EXISTS
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.GENERIC_WRITE
import platform.windows.GetLastError
import platform.windows.INVALID_HANDLE_VALUE

// okio's mustCreate on Windows is a non-atomic existence check followed by fopen.
// CREATE_NEW is atomic; no payload write can fail after the lock is acquired.
@OptIn(ExperimentalForeignApi::class)
internal actual fun tryCreateLock(fs: FileSystem, path: Path): Boolean {
    if (fs !== FileSystem.SYSTEM) return tryCreateWrappedLock(fs, path)
    val handle = CreateFileW(path.toString(), GENERIC_WRITE.convert(), 0u, null, CREATE_NEW.convert(), FILE_ATTRIBUTE_NORMAL.convert(), null)
    if (handle == INVALID_HANDLE_VALUE) {
        val error = GetLastError()
        if (error == ERROR_FILE_EXISTS.toUInt() || error == ERROR_ALREADY_EXISTS.toUInt()) return false
        throw IOException("cannot create $path: Windows error $error")
    }
    CloseHandle(handle)
    return true
}
