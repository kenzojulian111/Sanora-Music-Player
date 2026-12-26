package com.sonora.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.sonora.R
import com.sonora.ui.AppLanguage
import com.sonora.ui.LocalAppLanguage
import com.sonora.ui.selectLanguage

@Composable
internal fun LanguageDialog(dismiss: () -> Unit) {
    val context = LocalContext.current
    val current = LocalAppLanguage.current
    val gold = Color(0xFFE6CB94)
    val shape = RoundedCornerShape(26.dp)
    Dialog(onDismissRequest = dismiss) {
        Column(Modifier.fillMaxWidth().clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFA262528), Color(0xFA101013))))
            .border(1.dp, Color.White.copy(alpha = .15f), shape)
            .verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text(stringResource(R.string.language), Modifier.padding(8.dp), color = Color.White,
                style = MaterialTheme.typography.titleLarge)
            Column(Modifier.selectableGroup()) {
                AppLanguage.entries.forEach { language ->
                    val selected = current == language
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(if (selected) gold.copy(alpha = .10f) else Color.Transparent)
                        .selectable(selected, role = Role.RadioButton) {
                            dismiss()
                            if (!selected) context.selectLanguage(language)
                        }.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(language.nativeName, fontFamily = FontFamily.Default, lineHeight = 24.sp,
                                color = if (selected) gold else Color.White)
                            if (language.nativeName != language.englishName) {
                                Text(language.englishName, style = MaterialTheme.typography.bodySmall,
                                    color = Color.LightGray)
                            }
                        }
                        if (selected) Text("✓", color = gold, fontFamily = FontFamily.Default)
                    }
                }
            }
            Text(stringResource(R.string.language_note), Modifier.padding(8.dp), color = Color.LightGray,
                style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Default, lineHeight = 19.sp)
        }
    }
}
