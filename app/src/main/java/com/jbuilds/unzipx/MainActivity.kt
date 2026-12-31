package com.jbuilds.unzipx

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jbuilds.unzipx.ui.UnzipApp
import com.jbuilds.unzipx.ui.theme.UnzipTheme
import com.jbuilds.unzipx.viewmodel.ArchiveModel

class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<Uri?>(null)

    @Suppress("DEPRECATION")
    private fun receive(intent: Intent): Uri? =
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        }?.takeIf { it.scheme == "content" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) incoming = receive(intent)
        setContent {
            val model: ArchiveModel = viewModel()
            LaunchedEffect(incoming) {
                incoming?.let {
                    model.open(it)
                    incoming = null
                }
            }
            UnzipTheme(model) { UnzipApp(model) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incoming = receive(intent)
    }
}
