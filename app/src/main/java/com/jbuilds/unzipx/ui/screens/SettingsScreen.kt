package com.jbuilds.unzipx.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.jbuilds.unzipx.ui.components.SettingsChoiceRow
import com.jbuilds.unzipx.ui.components.SettingsGroup
import com.jbuilds.unzipx.ui.components.SettingsIcon
import com.jbuilds.unzipx.ui.components.SettingsRow
import com.jbuilds.unzipx.viewmodel.ArchiveModel

@Composable
internal fun SettingsScreen(model: ArchiveModel) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        SettingsGroup("Appearance") {
            listOf(
                    "System" to Icons.Default.SettingsBrightness,
                    "Light" to Icons.Default.LightMode,
                    "Dark" to Icons.Default.DarkMode,
                )
                .forEachIndexed { index, (mode, icon) ->
                    SettingsChoiceRow(
                        title = mode,
                        selected = model.theme == mode,
                        first = index == 0,
                        last = false,
                        leadingContent = { SettingsIcon(icon) },
                        onClick = { model.theme(mode) },
                    )
                }
            ToggleSetting(
                "Dynamic colors",
                "Use your wallpaper colors",
                Icons.Default.Palette,
                model.dynamic,
                model::dynamic,
                first = false,
                last = false,
            )
            ToggleSetting(
                "AMOLED black",
                "Pure black background in dark mode",
                Icons.Default.Contrast,
                model.amoled,
                model::amoled,
                first = false,
            )
        }
        SettingsGroup("Extraction") {
            ToggleSetting(
                "Smart folder flattening",
                "Avoid duplicate folders for single-root archives",
                Icons.Default.FolderCopy,
                model.flatten,
                model::flatten,
            )
        }
        SettingsGroup("About") {
            SettingsRow(
                "UnzipX",
                "0.1.0 · Development",
                leadingContent = { SettingsIcon(Icons.Default.FolderZip) },
            )
        }
    }
}

@Composable
private fun ToggleSetting(
    title: String,
    summary: String,
    icon: ImageVector,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    first: Boolean = true,
    last: Boolean = true,
) {
    SettingsRow(
        title = title,
        summary = summary,
        first = first,
        last = last,
        modifier =
            Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        leadingContent = { SettingsIcon(icon) },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                thumbContent = {
                    Icon(
                        if (checked) Icons.Default.Check else Icons.Default.Close,
                        null,
                        modifier = Modifier.size(SwitchDefaults.IconSize),
                    )
                },
            )
        },
    )
}
