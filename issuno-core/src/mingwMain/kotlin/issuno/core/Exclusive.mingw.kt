package issuno.core

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.addressOf
import okio.FileSystem
import okio.IOException
import okio.Path
import platform.windows.CREATE_NEW
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.DWORDVar
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.GENERIC_WRITE
import platform.windows.GetLastError
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.WriteFile

// okio's mustCreate on Windows checks exists() and then opens with "wb", so two processes can
// both "create" the same lock file. CREATE_NEW is the atomic create-if-absent of the Win32 API.
@OptIn(ExperimentalForeignApi::class)
internal actual fun createExclusive(fs: FileSystem, path: Path, text: String) {
    if (fs !== FileSystem.SYSTEM) {
        fs.write(path, mustCreate = true) { writeUtf8(text) }
        return
    }
    val handle = CreateFileW(path.toString(), GENERIC_WRITE.convert(), 0u, null, CREATE_NEW.convert(), FILE_ATTRIBUTE_NORMAL.convert(), null)
    if (handle == INVALID_HANDLE_VALUE) throw IOException("cannot create $path: Windows error ${GetLastError()}")
    try {
        val bytes = text.encodeToByteArray()
        memScoped {
            val written = alloc<DWORDVar>()
            if (bytes.isNotEmpty() && bytes.usePinned { WriteFile(handle, it.addressOf(0), bytes.size.convert(), written.ptr, null) } == 0) {
                throw IOException("cannot write $path: Windows error ${GetLastError()}")
            }
        }
    } finally {
        CloseHandle(handle)
    }
}
