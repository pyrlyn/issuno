package issuno.core

import platform.posix.stat

internal actual fun mtimeMillis(st: stat): Long = st.st_mtimespec.tv_sec * 1000 + st.st_mtimespec.tv_nsec / 1_000_000
