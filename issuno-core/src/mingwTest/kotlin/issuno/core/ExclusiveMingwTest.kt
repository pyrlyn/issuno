package issuno.core

import kotlinx.cinterop.convert
import okio.FileSystem
import okio.Path
import platform.windows.CREATE_NEW
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.ERROR_ACCESS_DENIED
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.GENERIC_READ
import platform.windows.GENERIC_WRITE
import platform.windows.GetLastError
import platform.windows.HANDLE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.OPEN_EXISTING
import platform.windows.Sleep
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.TransferMode
import kotlin.native.concurrent.Worker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val DELETE_ACCESS = 0x00010000u
private const val DELETE_ON_CLOSE = 0x04000000u

class ExclusiveMingwTest {
    private val fs = FileSystem.SYSTEM

    /** The previous holder deleted its lock, but another handle keeps the name until it is closed. */
    @OptIn(ObsoleteWorkersApi::class)
    @Test
    fun lockWaitsForAPendingDelete() {
        val dir = tempDir()
        val lock = dir / "id.lock"
        val worker = Worker.start()
        try {
            assertTrue(tryCreateLock(fs, lock))
            val lingering = open(lock, GENERIC_READ.convert())
            CloseHandle(open(lock, DELETE_ACCESS, DELETE_ON_CLOSE))

            val refused = CreateFileW(lock.toString(), GENERIC_WRITE.convert(), 0u, null, CREATE_NEW.convert(), FILE_ATTRIBUTE_NORMAL.convert(), null)
            assertEquals(INVALID_HANDLE_VALUE, refused)
            assertEquals(ERROR_ACCESS_DENIED.toUInt(), GetLastError())

            val closed = worker.execute(TransferMode.SAFE, { lingering }) {
                Sleep(50u)
                CloseHandle(it)
            }
            assertTrue(tryCreateLock(fs, lock), "the lock is free once the delete completes")
            closed.result
        } finally {
            worker.requestTermination().result
            fs.deleteRecursively(dir)
        }
    }

    private fun open(path: Path, access: UInt, flags: UInt = FILE_ATTRIBUTE_NORMAL.convert()): HANDLE? {
        val share = FILE_SHARE_READ.toUInt() or FILE_SHARE_WRITE.toUInt() or FILE_SHARE_DELETE.toUInt()
        val handle = CreateFileW(path.toString(), access, share, null, OPEN_EXISTING.convert(), flags, null)
        assertTrue(handle != INVALID_HANDLE_VALUE, "cannot open $path: Windows error ${GetLastError()}")
        return handle
    }
}
