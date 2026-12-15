package com.sonora

import android.graphics.BitmapFactory
import com.sonora.ui.nowplaying.writeSignalPng
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class SignalPngTest {
    @Test fun sameInputProducesSamePixelsAndLongReportsGrow() {
        fun render(text:String) = ByteArrayOutputStream().let { stream ->
            writeSignalPng(text,stream)
            val bytes=stream.toByteArray()
            BitmapFactory.decodeByteArray(bytes,0,bytes.size)
        }
        val line="Output UNVERIFIED\n"
        val image=render(line)
        assertTrue(image.sameAs(render(line)))
        assertTrue(render(line.repeat(12)).height>image.height)
    }
}
