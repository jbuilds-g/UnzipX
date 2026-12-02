package com.jbuilds.unzipx.ui.components

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import com.jbuilds.unzipx.archive.*
import kotlinx.coroutines.*
import java.util.Locale

import com.jbuilds.unzipx.viewmodel.Preview
@Composable
internal fun PreviewDialog(preview: Preview, close: () -> Unit) {
    val ext = preview.entry.path.substringAfterLast('.', "").lowercase()
    val bitmap = remember(preview) {
        if (ext in setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(preview.bytes, 0, preview.bytes.size, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                val options = BitmapFactory.Options().apply {
                    inSampleSize = 1
                    while (bounds.outWidth / inSampleSize > 2048 || bounds.outHeight / inSampleSize > 2048) inSampleSize *= 2
                }
                BitmapFactory.decodeByteArray(preview.bytes, 0, preview.bytes.size, options)
            } else null
        } else null
    }
    AlertDialog(onDismissRequest = close, title = { Text(preview.entry.path.substringAfterLast('/')) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                when {
                    bitmap != null -> Image(bitmap.asImageBitmap(), "Image preview", Modifier.fillMaxWidth())
                    ext in setOf("txt", "json", "log", "xml", "csv", "md", "html", "ini", "yaml", "yml", "kt", "java", "js", "css") -> Text(preview.bytes.copyOf(minOf(128 * 1024, preview.bytes.size)).toString(Charsets.UTF_8))
                    else -> Text("File type: " + ext + "\nSize: " + formatSize(preview.entry.size) + "\nVisual preview is not available for this file type.")
                }
            }
        }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
}
