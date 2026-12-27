package com.jbuilds.unzipx.ui.components

import java.util.Locale

internal fun formatSize(size: Long): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var n = size.toDouble()
    var i = 0
    while (n >= 1024 && i < units.lastIndex) {
        n /= 1024
        i++
    }
    return if (i == 0) "$size B" else String.format(Locale.getDefault(), "%.1f %s", n, units[i])
}
