package issuno.core

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.posix._pclose
import platform.posix._popen
import platform.posix.fgets

internal actual fun commandOutput(cmd: String): String? = memScoped {
    val f = _popen(cmd, "r") ?: return null
    val buf = allocArray<ByteVar>(512)
    val sb = StringBuilder()
    while (fgets(buf, 512, f) != null) sb.append(buf.toKString())
    if (_pclose(f) != 0) null else sb.toString()
}
