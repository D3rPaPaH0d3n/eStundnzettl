package com.estundnzettl.app

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.app.pdf.ReportPdfGenerator
import com.estundnzettl.app.pdf.ReportPdfInput
import com.estundnzettl.core.calc.PeriodStatsResult
import com.estundnzettl.core.locale.getLocale
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.YearMonth

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 35) // PdfRenderer text extraction
class ReportDayTotalTest {
    @Test fun daySplitAcrossPagesHasOneSubtotalOnItsFinalPage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val entries = (1..45).map { i ->
            Entry(EntryId.of(i.toLong()), date = "2026-12-01", netDuration = 7, project = "Job-$i")
        }
        val bytes = ReportPdfGenerator(I18n.load(context, "de")).generate(
            ReportPdfInput(entries, null, YearMonth.of(2026, 12), stats = PeriodStatsResult(), locale = getLocale(null)),
        )
        val file = File.createTempFile("day-total", ".pdf", context.cacheDir)
        try {
            file.writeBytes(bytes)
            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
                assertTrue(pdf.pageCount >= 2)
                val pages = (0 until pdf.pageCount).map { i -> pdf.openPage(i).use { page ->
                    page.textContents.joinToString(" ") { it.text }.replace(Regex("\\s+"), " ")
                } }
                assertEquals(1, pages.sumOf { Regex("Tagessumme").findAll(it).count() })
                val finalRowPage = pages.single { "Job-45" in it }
                assertTrue("Tagessumme" in finalRowPage && "5h 15m" in finalRowPage)
            }
        } finally {
            file.delete()
        }
    }
}
