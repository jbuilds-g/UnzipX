package com.jbuilds.unzipx.archive

internal object NativeZip {
    init {
        System.loadLibrary("unzipx_core")
    }

    external fun open(fd: Int): Long

    external fun list(handle: Long): String

    external fun extract(handle: Long, index: Int, fd: Int, limit: Long): Long

    external fun preview(handle: Long, index: Int): ByteArray

    external fun cancel(handle: Long)

    external fun progress(handle: Long): Long

    external fun close(handle: Long)
}
