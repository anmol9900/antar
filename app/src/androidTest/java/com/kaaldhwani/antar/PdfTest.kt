package com.kaaldhwani.antar

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun pdf(vararg pages: String): Uri {
        val doc = PdfDocument()
        pages.forEachIndexed { i, text ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(400, 400, i + 1).create())
            if (text.isNotEmpty()) page.canvas.drawText(text, 40f, 40f, Paint().apply { textSize = 14f })
            doc.finishPage(page)
        }
        val f = File(context.cacheDir, "test.pdf")
        f.outputStream().use(doc::writeTo)
        doc.close()
        return Uri.fromFile(f)
    }

    @Test
    fun aPdfGivesItsText() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM)
        val text = TextReader(context).read(pdf("The wall jump", "needs a longer window"))
        assertTrue(text, "The wall jump" in text && "needs a longer window" in text)
        val why = assertThrows(IOException::class.java) { TextReader(context).read(pdf("")) }.message!!
        assertTrue(why, "pictures of pages" in why)
    }
}
