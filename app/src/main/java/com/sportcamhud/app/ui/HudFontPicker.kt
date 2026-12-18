package com.sportcamhud.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

@Composable
fun HudFontPicker(selected: String, fonts: List<String>, inherit: Boolean = false, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val choices = (if (inherit) listOf("") else emptyList()) + fonts
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Font: " + selected.ifBlank { "Globalny" })
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (name in choices) {
                DropdownMenuItem(text = { Text(name.ifBlank { "Globalny" }) },
                    onClick = { open = false; onChange(name) })
            }
        }
    }
    if (selected.isNotBlank() && fonts.none { it.equals(selected, true) })
        Text("Font z presetu: $selected. Jeśli niedostępny, używany jest font zastępczy; zaimportuj oryginał.")
}
