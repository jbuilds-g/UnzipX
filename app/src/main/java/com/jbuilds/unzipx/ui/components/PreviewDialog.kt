package com.jbuilds.unzipx.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.jbuilds.unzipx.viewmodel.Preview
import com.jbuilds.unzipx.viewmodel.imagePreviewTypes
import com.jbuilds.unzipx.viewmodel.maxPreviewBytes
import com.jbuilds.unzipx.viewmodel.textPreviewTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PreviewDialog(preview: Preview, close: () -> Unit) {
    val entry = preview.entry
    val ext = entry.path.substringAfterLast('.', "").lowercase()
    val data = preview.bytes
    val image = data != null && ext in imagePreviewTypes
    var decoding by remember(preview) { mutableStateOf(image) }
    val bitmap by
        produceState<Bitmap?>(null, preview) {
            if (image && data != null) {
                value =
                    withContext(Dispatchers.Default) {
                        runCatching {
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null
                            else {
                                val options =
                                    BitmapFactory.Options().apply {
                                        inSampleSize = 1
                                        while (
                                            bounds.outWidth / inSampleSize > 2048 ||
                                                bounds.outHeight / inSampleSize > 2048
                                        ) inSampleSize *= 2
                                    }
                                BitmapFactory.decodeByteArray(data, 0, data.size, options)
                            }
                        }
                            .getOrNull()
                    }
            }
            decoding = false
        }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(entry.path.substringAfterLast('/')) },
        text = {
            Column(
                Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SelectionContainer {
                    Text(
                        "${entry.path}\n${formatSize(entry.size)} · Compressed: ${formatSize(entry.compressed)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                when {
                    entry.encrypted ->
                        Text("Password-protected entry. Encrypted previews are not supported yet.")
                    entry.size > maxPreviewBytes ->
                        Text("This file exceeds the 16 MB preview limit.")
                    decoding -> CircularProgressIndicator()
                    bitmap != null ->
                        Image(bitmap!!.asImageBitmap(), "Image preview", Modifier.fillMaxWidth())
                    data != null && ext in textPreviewTypes -> {
                        val limit = minOf(data.size, 128 * 1024)
                        SelectionContainer { Text(data.copyOf(limit).toString(Charsets.UTF_8)) }
                        if (limit < data.size)
                            Text("Preview truncated.", style = MaterialTheme.typography.labelSmall)
                    }
                    else -> Text("Visual preview unavailable for this file.")
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
    )
}
