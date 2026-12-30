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
import platform.windows.Sleep
import platform.windows.MoveFileExW
import platform.windows.MOVEFILE_REPLACE_EXISTING
import platform.windows.ERROR_SHARING_VIOLATION
import platform.windows.ERROR_LOCK_VIOLATION
import platform.windows.ERROR_ACCESS_DENIED

private const val BUSY_RETRIES = 20
private const val BUSY_DELAY_MS = 10u

/** Another process has the file open, or its delete is still pending. Both clear within milliseconds. */
private fun isTransientBusy(error: UInt): Boolean =
    error == ERROR_SHARING_VIOLATION.toUInt() || error == ERROR_LOCK_VIOLATION.toUInt() ||
        error == ERROR_ACCESS_DENIED.toUInt()

// okio's mustCreate on Windows is a non-atomic existence check followed by fopen.
// CREATE_NEW is atomic; no payload write can fail after the lock is acquired.
// While the holder's delete is pending, CREATE_NEW reports ERROR_ACCESS_DENIED instead of "exists".
// Retry that briefly; a directory that really denies access still fails after BUSY_RETRIES.
@OptIn(ExperimentalForeignApi::class)
internal actual fun tryCreateLock(fs: FileSystem, path: Path): Boolean {
    if (fs !== FileSystem.SYSTEM) return tryCreateWrappedLock(fs, path)
    var attempt = 0
    while (true) {
        val handle = CreateFileW(path.toString(), GENERIC_WRITE.convert(), 0u, null, CREATE_NEW.convert(), FILE_ATTRIBUTE_NORMAL.convert(), null)
        if (handle != INVALID_HANDLE_VALUE) {
            CloseHandle(handle)
            return true
        }
        val error = GetLastError()
        if (error == ERROR_FILE_EXISTS.toUInt() || error == ERROR_ALREADY_EXISTS.toUInt()) return false
        if (!isTransientBusy(error) || attempt == BUSY_RETRIES) throw IOException("cannot create $path: Windows error $error")
        attempt++
        Sleep(BUSY_DELAY_MS)
    }
}

// A concurrent Okio reader can briefly keep the destination open without delete sharing.
@OptIn(ExperimentalForeignApi::class)
internal actual fun atomicReplace(fs: FileSystem, source: Path, target: Path) {
    if (fs !== FileSystem.SYSTEM) {
        fs.atomicMove(source, target)
        return
    }
    for (attempt in 0..BUSY_RETRIES) {
        if (MoveFileExW(source.toString(), target.toString(), MOVEFILE_REPLACE_EXISTING.convert()) != 0) return
        val error = GetLastError()
        if (!isTransientBusy(error) || attempt == BUSY_RETRIES) throw IOException("cannot replace $target: Windows error $error")
        Sleep(BUSY_DELAY_MS)
    }
}
