package com.sonora.ui.nowplaying

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.sonora.BuildConfig
import kotlinx.coroutines.*
import java.io.OutputStream

internal fun writeSignalPng(text:String, out:OutputStream) {
    val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { color=0xfff5f5f7.toInt(); textSize=38f }
    val layout = StaticLayout.Builder.obtain(text,0,text.length,paint,1296).setLineSpacing(8f,1f).build()
    val bitmap = createBitmap(1440,layout.height+144)
    try {
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xff111113.toInt())
        canvas.translate(72f,72f)
        layout.draw(canvas)
        check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out))
    } finally { bitmap.recycle() }
}

@Composable
internal fun ExportSignal(report: () -> PipelineReport) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var frozen by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val text = frozen
        frozen = null
        if (uri != null && text != null) scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri,"wt")).use { writeSignalPng(text,it) }
                }
                "Signal Path saved"
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { "Could not save Signal Path" }
            Toast.makeText(context,result,Toast.LENGTH_SHORT).show()
        }
    }
    OutlinedButton(onClick={
        frozen = redactSensitive(report().exportText(BuildConfig.VERSION_NAME))
        picker.launch("SONORA-Signal-Path.png")
    }) { Text("Export snapshot · PNG") }
}
