package com.estundnzettl.app.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Base64
import com.estundnzettl.app.i18n.I18n
import com.estundnzettl.core.calc.DayBalanceMeta
import com.estundnzettl.core.calc.OnCallPeriod
import com.estundnzettl.core.calc.WorkCodes
import com.estundnzettl.core.calc.buildDayBalanceMetaMap
import com.estundnzettl.core.model.PdfDisplayConfig
import com.estundnzettl.core.calc.getEffectivePdfDisplay
import com.estundnzettl.core.calc.getEffectiveReportBranding
import com.estundnzettl.core.calc.isOvernightShift
import com.estundnzettl.core.calc.OvertimeAccountMonth
import com.estundnzettl.core.calc.VacationBalance
import com.estundnzettl.core.calc.formatHalfDays
import com.estundnzettl.core.calc.resolveEffectiveRules
import com.estundnzettl.core.calc.PeriodStatsResult
import com.estundnzettl.core.format.formatSignedTime
import com.estundnzettl.core.format.formatTime
import com.estundnzettl.core.locale.AppLocale
import com.estundnzettl.core.model.Attachment
import com.estundnzettl.core.model.CalculationConfig
import com.estundnzettl.core.model.Entry
import com.estundnzettl.core.model.EntryType
import com.estundnzettl.core.model.OvertimeMode
import com.estundnzettl.core.model.UserData
import com.estundnzettl.core.model.WorkCode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale as JavaLocale

/**
 * Eingaben für [ReportPdfGenerator.generate] — Pendant zu den Props von
 * ReportPdfDocument.tsx. `entries` ist die bereits gefilterte, aufsteigend
 * sortierte Liste des Berichtszeitraums.
 */
data class ReportPdfInput(
    val entries: List<Entry>,
    val userData: UserData?,
    val monthDate: YearMonth,
    /** null = ganzer Monat, sonst KW-Nummer. */
    val filterWeek: Int? = null,
    val stats: PeriodStatsResult,
    val workCodes: List<WorkCode> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    /** Aufgelöste Dateien der [attachments] (Attachment.id → Datei) für die Anhang-Seiten. */
    val attachmentFiles: Map<String, File> = emptyMap(),
    val customNote: String = "",
    val locale: AppLocale,
    val calculationConfig: CalculationConfig? = null,
    /** ZA-Konto des Berichtsmonats (nur Monatsbericht, null = aus). */
    val overtimeAccount: OvertimeAccountMonth? = null,
    /** Urlaubsbilanz Stand Ende des Berichtsmonats (null = kein Anspruch). */
    val vacationBalance: VacationBalance? = null,
    val onCallPeriods: List<OnCallPeriod> = emptyList(),
)

/**
 * Vektor-PDF-Erzeugung des Stundenzettels via android.graphics.pdf —
 * Layout-Port von ReportPdfDocument.tsx (@react-pdf/renderer). Maße in
 * PDF-Punkten (1/72"), A4 hochkant, Seitenumbruch mit wiederholtem
 * Kopf + Tabellenkopf wie das `fixed`-Verhalten von react-pdf.
 *
 * Schrift: System-Sans (auf Android = Roboto) — identisch zur im
 * Original registrierten Roboto-Familie.
 */
class ReportPdfGenerator(
    private val i18n: I18n,
) {

    // ─── Farbpalette (1:1 aus ReportPdfDocument) ────────────────────
    private object C {
        val textBlack = Color.parseColor("#000000")
        val textDark = Color.parseColor("#27272a")
        val textMedium = Color.parseColor("#52525b")
        val textLight = Color.parseColor("#a1a1aa")
        val bgGray = Color.parseColor("#fafafa")
        val bgZebra = Color.parseColor("#f4f4f5")
        val bgBlueLight = Color.parseColor("#eff6ff")
        val bgOnCall = Color.parseColor("#ffedd5")
        val textBlue = Color.parseColor("#1e40af")
        val textRed = Color.parseColor("#b91c1c")
        val textGreen = Color.parseColor("#15803d")
        val textPurple = Color.parseColor("#7e22ce")
        val borderDark = Color.parseColor("#27272a")
        val borderLight = Color.parseColor("#e4e4e7")
    }

    // A4-Portrait in Punkt + Seitenränder wie styles.page
    private companion object {
        const val PAGE_W = 595
        const val PAGE_H = 842
        const val PAD_L = 18f
        const val PAD_R = 18f
        const val PAD_T = 18f
        const val PAD_B = 22f
        const val CONTENT_RIGHT = PAGE_W - PAD_R

        // Spaltenbreiten (COL in ReportPdfDocument)
        const val DAY_FOOTER_HEIGHT = 18f
        const val COL_DATE = 60f
        const val COL_TIME = 80f
        const val COL_CODE = 65f
        const val COL_HOURS = 38f
        const val COL_BALANCE = 42f

        // Optionaler Firmen-Briefkopf
        const val LOGO_MAX_W = 120f
        const val LOGO_MAX_H = 42f
        const val LOGO_GAP = 10f
        const val FOOTER_BOTTOM = 14f
        const val FOOTER_MAX_LINES = 5

        // Anhang-Seiten: Kopfhöhe bis zum Beginn des Dokument-Rasters
        const val ATTACHMENT_HEAD_H = 40f
    }

    private fun t(key: String, vararg args: Pair<String, Any?>): String = i18n.t(key, *args)

    private val javaLocale: JavaLocale =
        if (i18n.language == "en") JavaLocale.ENGLISH else JavaLocale.GERMAN

    // ─── Paint-Fabriken ─────────────────────────────────────────────

    private fun textPaint(
        sizePt: Float,
        color: Int,
        bold: Boolean = false,
        italic: Boolean = false,
        letterSpacingPt: Float = 0f,
    ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePt
        this.color = color
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        typeface = Typeface.create(Typeface.SANS_SERIF, style)
        if (letterSpacingPt > 0f) letterSpacing = letterSpacingPt / sizePt
    }

    private fun linePaint(color: Int, widthPt: Float, dashed: Boolean = false): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = widthPt
            if (dashed) pathEffect = DashPathEffect(floatArrayOf(2f, 2f), 0f)
        }

    private fun fillPaint(color: Int): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }

    private val TextPaint.lineHeight: Float
        get() = fontMetrics.descent - fontMetrics.ascent

    /** Zeichnet einzeiligen Text mit Oberkante bei [top]. */
    private fun Canvas.drawTextTop(text: String, x: Float, top: Float, paint: TextPaint) {
        drawText(text, x, top - paint.fontMetrics.ascent, paint)
    }

    /** Rechtsbündiger einzeiliger Text, rechte Kante bei [right]. */
    private fun Canvas.drawTextTopRight(text: String, right: Float, top: Float, paint: TextPaint) {
        drawText(text, right - paint.measureText(text), top - paint.fontMetrics.ascent, paint)
    }

    private fun staticLayout(
        text: CharSequence,
        paint: TextPaint,
        width: Float,
        spacingMult: Float = 1f,
        align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL,
    ): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt().coerceAtLeast(1))
            .setAlignment(align)
            .setLineSpacing(0f, spacingMult)
            .setIncludePad(false)
            .build()

    // ─── Datum/Monats-Formatierung (Port von formatDateParts) ───────

    private fun formatDateParts(dateStr: String): Pair<String, String> {
        val d = LocalDate.parse(dateStr)
        val wd = d.dayOfWeek.getDisplayName(TextStyle.SHORT, javaLocale).take(2)
        val ds = if (i18n.language == "en") {
            d.format(DateTimeFormatter.ofPattern("MM/dd"))
        } else {
            d.format(DateTimeFormatter.ofPattern("dd.MM."))
        }
        return wd to ds
    }

    private fun monthLabel(month: YearMonth): String =
        month.atDay(1).format(DateTimeFormatter.ofPattern("LLLL yyyy", javaLocale))

    // ─── Haupteinstieg ──────────────────────────────────────────────

    fun generate(input: ReportPdfInput): ByteArray {
        val simple = input.userData?.simpleMode == true
        val display = if (simple) PdfDisplayConfig(
            showBalance = false, showTargetTime = false, showOvertimeSplit = false,
            showVacationBalance = false, showOvertimeAccount = false, showWorkCodeColumn = false,
            showAttachmentsList = false, embedAttachments = false,
        ) else getEffectivePdfDisplay(input.calculationConfig)
        val showOvertimeColumns = !simple && resolveEffectiveRules(input.locale, input.calculationConfig).overtimeMode != OvertimeMode.NONE
        val showCode = display.showWorkCodeColumn
        val showBalance = display.showBalance

        val workCodeLabels = input.workCodes.associate { it.id to it.label }
        val attachmentsByEntry = input.attachments.groupBy { it.entryId }
        val dayMeta = buildDayBalanceMetaMap(
            input.entries, input.userData, input.locale, input.calculationConfig,
        )

        // Firmen-Briefkopf: null → Kopf, Seitenrand und Umbruch exakt wie bisher
        val branding = getEffectiveReportBranding(input.userData)
        val logoBitmap = branding?.logo?.let { decodeLogoDataUrl(it) }
        val footer = branding?.footerLines?.takeIf { it.isNotEmpty() }?.let { buildFooter(it) }
        val contentBottom = footer?.let { it.ruleY - 6f } ?: (PAGE_H - PAD_B)

        // Spaltengeometrie abhängig von den Anzeige-Toggles
        val xDate = PAD_L
        val xTime = xDate + COL_DATE
        val xProject = xTime + COL_TIME
        val balanceRight = CONTENT_RIGHT
        val hoursRight = balanceRight - (if (showBalance) COL_BALANCE else 0f)
        val codeLeft = hoursRight - COL_HOURS - (if (showCode) COL_CODE else 0f)
        val projectWidth = codeLeft - xProject - 6f // paddingRight 6

        val doc = PdfDocument()
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var y = PAD_T

        fun startPage() {
            pageNumber++
            page = doc.startPage(
                PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber).create(),
            )
            canvas = page!!.canvas
            footer?.let { drawFooter(canvas!!, it) }
            y = PAD_T
            y = drawHeader(canvas!!, y, input, logoBitmap)
            y = drawTableHead(canvas, y, showCode, showBalance, xDate, xTime, xProject, codeLeft, hoursRight, balanceRight)
        }

        fun endPage() {
            page?.let { doc.finishPage(it) }
            page = null
        }

        fun ensureSpace(needed: Float): Boolean {
            if (y + needed > contentBottom) {
                endPage()
                startPage()
                return true
            }
            return false
        }

        startPage()

        // ── Zeilen ──────────────────────────────────────────────────
        var previousRecordDate: String? = null
        fun drawRecord(record: ReportTableRow.Record) {
            val e = record.entry
            val row = buildRow(
                e = e,
                sameDay = previousRecordDate == e.date,
                showOvernight = !simple,
                workCodeLabels = workCodeLabels,
                attachments = attachmentsByEntry[e.id].orEmpty(),
                meta = dayMeta[e.id],
                showAttachments = display.showAttachmentsList,
                projectWidth = projectWidth,
            )
            val newPage = ensureSpace(row.height)
            drawRow(
                canvas!!, y, row, e, newPage, record.background,
                showCode, showBalance,
                xDate, xTime, xProject, codeLeft, hoursRight, balanceRight,
            )
            y += row.height
            previousRecordDate = e.date
        }

        for (line in input.tableRows(display.showOnCall)) {
            when (line) {
                is ReportTableRow.Record -> drawRecord(line)
                is ReportTableRow.Band -> {
                    val paint = textPaint(9f, C.textDark, bold = true)
                    val height = 4f + paint.lineHeight + 4f + 0.5f
                    ensureSpace(height)
                    val c = canvas!!
                    c.drawRect(PAD_L, y, CONTENT_RIGHT, y + height, fillPaint(C.bgOnCall))
                    drawDate(c, line.date, xDate, y + 4f)
                    val label = when (line.marker) {
                        ReportTableRow.Marker.START -> t("reports.onCallStart")
                        ReportTableRow.Marker.END -> t("reports.onCallEnd")
                        ReportTableRow.Marker.DATE_ONLY -> null
                    }
                    if (label != null) {
                        c.drawTextTop(line.time, xTime, y + 4f, paint)
                        c.drawTextTop(label, xProject, y + 4f, paint)
                    }
                    y += height
                }
            }
        }

        // ── Summary (wrap=false → am Stück auf eine Seite) ──────────
        if (display.showSummary) {
            val vac = input.vacationBalance?.takeIf { display.showVacationBalance }
            val account = input.overtimeAccount
                ?.takeIf { display.showOvertimeAccount && input.filterWeek == null }
            val summaryHeight = drawSummary(
                null, 0f, input, display.showTargetTime, display.showBalance,
                display.showOvertimeSplit && showOvertimeColumns, vac, account,
            )
            ensureSpace(8f + summaryHeight)
            y += 8f
            // Box-Hintergrund + Rahmen zuerst (Höhe aus dem Messdurchlauf)
            val box = RectF(PAD_L, y, CONTENT_RIGHT, y + summaryHeight)
            canvas!!.drawRoundRect(box, 4f, 4f, fillPaint(C.bgGray))
            canvas.drawRoundRect(box, 4f, 4f, linePaint(C.borderLight, 0.5f))
            drawSummary(
                canvas, y, input, display.showTargetTime, display.showBalance,
                display.showOvertimeSplit && showOvertimeColumns, vac, account,
            )
            y += summaryHeight
        }

        // ── Notiz-Block (wrap=false) ────────────────────────────────
        if (display.showCustomNote && input.customNote.isNotBlank()) {
            val noteHeight = drawNote(null, 0f, input.customNote)
            ensureSpace(14f + noteHeight)
            y += 14f
            drawNote(canvas!!, y, input.customNote)
            y += noteHeight
        }

        endPage()

        // ── Anhang-Seiten (eigenes Layout, Berichtsseiten bleiben unverändert) ──
        if (display.embedAttachments && input.attachments.isNotEmpty()) {
            pageNumber = appendAttachmentPages(doc, pageNumber, input, footer, contentBottom)
        }

        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray()
    }

    // ─── Anhang-Seiten ──────────────────────────────────────────────

    /**
     * Hängt jedes Dokument des Zeitraums als eigene Seite(n) an: Kopf mit
     * Bezeichnung, Datum und Seitenzähler, darunter das eingepasste Raster.
     * Liefert die zuletzt vergebene Seitennummer.
     */
    private fun appendAttachmentPages(
        doc: PdfDocument,
        firstPageNumber: Int,
        input: ReportPdfInput,
        footer: FooterLayout?,
        contentBottom: Float,
    ): Int {
        var pageNumber = firstPageNumber
        val entryOrder = input.entries.withIndex().associate { (i, e) -> e.id to i }
        val entryDates = input.entries.associate { it.id to it.date }
        val ordered = input.attachments
            .filter { it.entryId in entryOrder }
            .sortedWith(compareBy<Attachment>({ entryOrder[it.entryId] }, { it.createdAt }))

        val boxTop = PAD_T + ATTACHMENT_HEAD_H
        val boxW = CONTENT_RIGHT - PAD_L
        val boxH = contentBottom - boxTop
        val (maxW, maxH) = rasterSizeForBox(boxW, boxH)
        val rasterizer = AttachmentRasterizer(maxW, maxH)
        var budget = MAX_EMBEDDED_ATTACHMENT_PAGES
        val skipped = mutableListOf<String>()

        fun newPage(): PdfDocument.Page {
            pageNumber++
            val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber).create())
            footer?.let { drawFooter(page.canvas, it) }
            return page
        }

        for (attachment in ordered) {
            if (budget <= 0) {
                skipped += attachment.label
                continue
            }
            val date = entryDates[attachment.entryId]
            val file = input.attachmentFiles[attachment.id]
            var drawn = 0
            file?.let {
                rasterizer.rasterize(it, attachment.mimeType, budget) { index, pageCount, bitmap ->
                    val page = newPage()
                    val counter = t("reports.attachmentPages.page", "current" to index + 1, "total" to pageCount)
                    drawAttachmentHead(page.canvas, attachment, date, counter)
                    val scale = minOf(boxW / bitmap.width, boxH / bitmap.height)
                    val w = bitmap.width * scale
                    val h = bitmap.height * scale
                    val left = PAD_L + (boxW - w) / 2f
                    val rect = RectF(left, boxTop, left + w, boxTop + h)
                    page.canvas.drawBitmap(bitmap, null, rect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                    page.canvas.drawRect(rect, linePaint(C.borderLight, 0.5f))
                    val remaining = pageCount - (index + 1)
                    if (index + 1 == budget && remaining > 0) {
                        val more = t("reports.attachmentPages.morePages", "count" to remaining)
                        val moreTop = minOf(rect.bottom + 4f, contentBottom - 10f)
                        page.canvas.drawTextTop(more, PAD_L, moreTop, textPaint(7.5f, C.textMedium, italic = true))
                    }
                    doc.finishPage(page)
                    drawn++
                }
            }
            // Fehlt die Datei (z. B. nach einer Wiederherstellung) oder ist sie
            // nicht lesbar: Platzhalter mit dem passenden Hinweis
            if (drawn == 0) {
                val page = newPage()
                drawAttachmentHead(page.canvas, attachment, date, null)
                val missing = file == null || !file.isFile
                val notice = staticLayout(
                    t(if (missing) "reports.attachmentPages.missing" else "reports.attachmentPages.unreadable"),
                    textPaint(9f, C.textMedium, italic = true),
                    boxW,
                )
                page.canvas.save()
                page.canvas.translate(PAD_L, boxTop)
                notice.draw(page.canvas)
                page.canvas.restore()
                doc.finishPage(page)
                drawn = 1
            }
            budget -= drawn
        }

        if (skipped.isNotEmpty()) {
            val page = newPage()
            val titlePaint = textPaint(10f, C.textDark, bold = true)
            page.canvas.drawTextTop(t("reports.attachmentPages.moreDocuments"), PAD_L, PAD_T, titlePaint)
            val list = staticLayout(
                skipped.joinToString("\n") { "• $it" },
                textPaint(9f, C.textDark),
                boxW,
                spacingMult = 1.2f,
            )
            page.canvas.save()
            page.canvas.translate(PAD_L, PAD_T + titlePaint.lineHeight + 8f)
            list.draw(page.canvas)
            page.canvas.restore()
            doc.finishPage(page)
        }
        return pageNumber
    }

    /** Kopf einer Anhang-Seite: "ANHANG · Bezeichnung", rechts Datum + Seitenzähler. */
    private fun drawAttachmentHead(canvas: Canvas, attachment: Attachment, date: String?, counter: String?) {
        val titlePaint = textPaint(10f, C.textDark, bold = true)
        val metaPaint = textPaint(8f, C.textMedium)
        val filePaint = textPaint(7f, C.textLight)

        val meta = listOfNotNull(
            date?.let { formatDateParts(it).let { (wd, ds) -> "$wd $ds" } },
            counter,
        ).joinToString(" · ")
        val metaW = metaPaint.measureText(meta)
        val titleW = CONTENT_RIGHT - PAD_L - metaW - 12f
        val title = TextUtils.ellipsize(
            t("reports.attachmentPages.title").uppercase(javaLocale) + " · " + attachment.label,
            titlePaint, titleW.coerceAtLeast(40f), TextUtils.TruncateAt.END,
        ).toString()

        canvas.drawTextTop(title, PAD_L, PAD_T, titlePaint)
        canvas.drawTextTopRight(meta, CONTENT_RIGHT, PAD_T + 1.5f, metaPaint)
        val fileTop = PAD_T + titlePaint.lineHeight + 1f
        canvas.drawTextTop(attachment.fileName, PAD_L, fileTop, filePaint)
        val ruleY = fileTop + filePaint.lineHeight + 4f
        canvas.drawLine(PAD_L, ruleY, CONTENT_RIGHT, ruleY, linePaint(C.borderDark, 1f))
    }

    // ─── Kopfzeile (styles.headerRow, fixed) ────────────────────────

    private fun drawHeader(canvas: Canvas, top: Float, input: ReportPdfInput, logo: Bitmap?): Float {
        val titlePaint = textPaint(18f, C.textDark, bold = true, letterSpacingPt = 0.4f)
        val companyPaint = textPaint(9f, C.textMedium, bold = true)
        val namePaint = textPaint(9.5f, C.textBlack, bold = true)
        val monthPaint = textPaint(8.5f, C.textMedium)

        val company = input.userData?.company.orEmpty()
        val name = input.userData?.name.orEmpty()
        val monthText = monthLabel(input.monthDate) + if (input.filterWeek != null) {
            " (${t("dashboard.calendarWeekShort", "week" to input.filterWeek)})"
        } else {
            ""
        }
        val photoBitmap = decodeDataUrl(input.userData?.photo)

        // Firmenlogo links vor dem Titel, Seitenverhältnis bleibt erhalten
        val logoScale = logo?.let { minOf(LOGO_MAX_W / it.width, LOGO_MAX_H / it.height) } ?: 0f
        val logoW = logo?.let { it.width * logoScale } ?: 0f
        val logoH = logo?.let { it.height * logoScale } ?: 0f
        val titleX = if (logo != null) PAD_L + logoW + LOGO_GAP else PAD_L

        val leftH = titlePaint.lineHeight +
            (if (company.isNotEmpty()) 2f + companyPaint.lineHeight else 0f)
        val metaH = namePaint.lineHeight + 1f + monthPaint.lineHeight
        val rightH = maxOf(metaH, if (photoBitmap != null) 38f else 0f)
        val contentH = maxOf(leftH, rightH, logoH)

        if (logo != null) {
            val logoTop = top + contentH - logoH
            canvas.drawBitmap(
                logo, null, RectF(PAD_L, logoTop, PAD_L + logoW, logoTop + logoH),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            )
        }

        // alignItems flex-end → Blöcke an der Unterkante ausrichten
        var ly = top + contentH - leftH
        canvas.drawTextTop(t("reports.title").uppercase(javaLocale), titleX, ly, titlePaint)
        ly += titlePaint.lineHeight
        if (company.isNotEmpty()) {
            canvas.drawTextTop(company, titleX, ly + 2f, companyPaint)
        }

        val avatarSize = 38f
        val metaRight = if (photoBitmap != null) CONTENT_RIGHT - avatarSize - 8f else CONTENT_RIGHT
        var ry = top + contentH - metaH
        canvas.drawTextTopRight(name, metaRight, ry, namePaint)
        ry += namePaint.lineHeight + 1f
        canvas.drawTextTopRight(monthText, metaRight, ry, monthPaint)

        if (photoBitmap != null) {
            val left = CONTENT_RIGHT - avatarSize
            val avatarTop = top + contentH - avatarSize
            val rect = RectF(left, avatarTop, left + avatarSize, avatarTop + avatarSize)
            canvas.save()
            val clip = Path().apply { addOval(rect, Path.Direction.CW) }
            canvas.clipPath(clip)
            canvas.drawBitmap(photoBitmap, null, coverRect(photoBitmap, rect), fillPaint(Color.WHITE))
            canvas.restore()
            canvas.drawOval(rect, linePaint(C.borderLight, 1f))
        }

        val borderY = top + contentH + 8f
        canvas.drawLine(PAD_L, borderY, CONTENT_RIGHT, borderY, linePaint(C.borderDark, 2f))
        return borderY + 2f + 10f
    }

    // ─── Firmen-Fußzeile (optional, auf jeder Seite) ────────────────

    private class FooterLayout(val layout: StaticLayout, val textTop: Float, val ruleY: Float)

    private fun buildFooter(lines: List<String>): FooterLayout {
        val text = lines.joinToString("\n")
        val paint = textPaint(7f, C.textMedium)
        val width = (CONTENT_RIGHT - PAD_L).toInt()
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(false)
            .setMaxLines(FOOTER_MAX_LINES)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        val textTop = PAGE_H - FOOTER_BOTTOM - layout.height
        return FooterLayout(layout, textTop, textTop - 4f)
    }

    private fun drawFooter(canvas: Canvas, footer: FooterLayout) {
        canvas.drawLine(PAD_L, footer.ruleY, CONTENT_RIGHT, footer.ruleY, linePaint(C.borderLight, 0.5f))
        canvas.save()
        canvas.translate(PAD_L, footer.textTop)
        footer.layout.draw(canvas)
        canvas.restore()
    }

    /** Skaliert das Bitmap auf "cover" innerhalb von [target]. */
    private fun coverRect(bitmap: Bitmap, target: RectF): RectF {
        val scale = maxOf(target.width() / bitmap.width, target.height() / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        val cx = target.centerX()
        val cy = target.centerY()
        return RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    private fun decodeDataUrl(dataUrl: String?): Bitmap? {
        if (dataUrl.isNullOrBlank()) return null
        return try {
            val base64 = dataUrl.substringAfter("base64,", "")
            if (base64.isEmpty()) return null
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    // ─── Tabellenkopf (styles.thead, fixed) ─────────────────────────

    private fun drawTableHead(
        canvas: Canvas,
        top: Float,
        showCode: Boolean,
        showBalance: Boolean,
        xDate: Float,
        xTime: Float,
        xProject: Float,
        codeLeft: Float,
        hoursRight: Float,
        balanceRight: Float,
    ): Float {
        val th = textPaint(7.5f, C.textMedium, bold = true, letterSpacingPt = 0.3f)
        val textTop = top + 4f
        canvas.drawTextTop(t("reports.columns.date").uppercase(javaLocale), xDate, textTop, th)
        canvas.drawTextTop(t("reports.columns.time").uppercase(javaLocale), xTime, textTop, th)
        canvas.drawTextTop(t("reports.columns.project").uppercase(javaLocale), xProject, textTop, th)
        if (showCode) {
            canvas.drawTextTop(t("reports.columns.code").uppercase(javaLocale), codeLeft, textTop, th)
        }
        canvas.drawTextTopRight(t("reports.columns.hours").uppercase(javaLocale), hoursRight, textTop, th)
        if (showBalance) {
            canvas.drawTextTopRight(t("reports.columns.balance").uppercase(javaLocale), balanceRight, textTop, th)
        }
        val bottom = textTop + th.lineHeight + 4f
        canvas.drawLine(PAD_L, bottom, CONTENT_RIGHT, bottom, linePaint(C.borderDark, 2f))
        return bottom + 2f
    }

    // ─── Zeile (Row-Komponente) ─────────────────────────────────────

    private class RowLayout(
        val height: Float,
        val sameDay: Boolean,
        val timeLine1: String?,
        val timeLine1Paint: TextPaint,
        val timeLine2: String?,
        val timeLine2Paint: TextPaint?,
        val projectLayout: StaticLayout,
        val attachmentLayout: StaticLayout?,
        val codeLayout: StaticLayout?,
        val hoursText: String,
        val hoursPaint: TextPaint,
        val balanceText: String?,
        val balancePaint: TextPaint?,
        val meta: DayBalanceMeta?,
        val subtotalMinutes: Int?,
        /** "Nächtigung" unter der Tätigkeit — unabhängig von der Code-Spalte sichtbar. */
        val overnightLayout: StaticLayout? = null,
    )

    private fun buildRow(
        e: Entry,
        sameDay: Boolean,
        showOvernight: Boolean,
        workCodeLabels: Map<Int, String>,
        attachments: List<Attachment>,
        meta: DayBalanceMeta?,
        showAttachments: Boolean,
        projectWidth: Float,
    ): RowLayout {
        val timeBold = textPaint(9f, C.textDark, bold = true)
        val emptyDash = textPaint(9f, C.textLight)

        // Zeit-Zelle
        var line1: String? = null
        var line1Paint = timeBold
        var line2: String? = null
        var line2Paint: TextPaint? = null
        if (!e.start.isNullOrEmpty() && !e.end.isNullOrEmpty()) {
            val suffix = if (isOvernightShift(e.start!!, e.end!!)) "⁺¹" else ""
            line1 = "${e.start} – ${e.end}$suffix"
            if (e.type == EntryType.WORK) {
                if (e.pause > 0) {
                    line2 = t("reports.pauseMin", "minutes" to e.pause).uppercase(javaLocale)
                    line2Paint = textPaint(6.5f, C.textMedium)
                } else {
                    line2 = t("reports.noPauseUpper").uppercase(javaLocale)
                    line2Paint = textPaint(6.5f, C.textLight)
                }
            }
        } else if (e.type == EntryType.PUBLIC_HOLIDAY) {
            line1 = t("entryTypes.holiday")
        } else {
            line1 = "—"
            line1Paint = emptyDash
        }

        // Projekt
        var projectColor = C.textMedium
        var projectText = e.project.orEmpty()
        when (e.type) {
            EntryType.PUBLIC_HOLIDAY -> {
                projectColor = C.textBlue
                projectText = e.project.takeUnless { it.isNullOrEmpty() } ?: t("reports.publicHoliday")
            }
            EntryType.TIME_COMP -> {
                projectColor = C.textPurple
                projectText = t("entryTypes.timeComp")
            }
            EntryType.VACATION -> projectText = t("entryTypes.vacation")
            EntryType.SICK -> projectText = t("entryTypes.sick")
            EntryType.DAY_OFF -> projectText = t("entryTypes.dayOff")
            else -> {}
        }
        val projectLayout = staticLayout(projectText, textPaint(9f, projectColor, bold = true), projectWidth)

        val overnightLayout = if (showOvernight && e.overnight) {
            staticLayout(t("reports.overnight"), textPaint(7f, C.textPurple, bold = true), projectWidth)
        } else {
            null
        }

        val attachmentLayout = if (showAttachments && attachments.isNotEmpty()) {
            val text = t("reports.documentsLabel") + " " + attachments.joinToString(", ") { it.label }
            staticLayout(text, textPaint(6.5f, C.textLight), projectWidth)
        } else {
            null
        }

        // Stunden
        var hoursText = formatTime(e.netDuration)
        var hoursPaint = textPaint(9f, C.textDark, bold = true)
        if (e.type == EntryType.WORK && e.code == WorkCodes.DRIVE) {
            hoursText = "—"
            hoursPaint = textPaint(9f, C.textLight)
        } else if (e.type == EntryType.PUBLIC_HOLIDAY) {
            hoursPaint = textPaint(9f, C.textBlue, bold = true)
        } else if (e.type == EntryType.TIME_COMP) {
            hoursText = "—"
            hoursPaint = textPaint(9f, C.textPurple, bold = true)
        } else if (e.type == EntryType.DAY_OFF) {
            hoursText = "—"
            hoursPaint = textPaint(9f, C.textLight)
        }

        // Saldo
        var balanceText: String? = null
        var balancePaint: TextPaint? = null
        if (meta?.showBalance == true) {
            balanceText = formatSignedTime(meta.balance)
            balancePaint = textPaint(
                7.5f,
                if (meta.balance >= 0) C.textGreen else C.textRed,
                bold = true,
            )
        }

        // Code — in der Spaltenbreite umbrechen statt in STD./SALDO zu laufen
        val codeLabel = e.code?.let { workCodeLabels[it] }.orEmpty()
        val codeLayout = if (codeLabel.isNotEmpty()) {
            staticLayout(codeLabel, textPaint(7.5f, C.textMedium), COL_CODE - 6f)
        } else {
            null
        }

        val timeH = line1Paint.lineHeight + (line2Paint?.let { 1f + it.lineHeight } ?: 0f)
        val projectH = projectLayout.height.toFloat() +
            (overnightLayout?.let { 1.5f + it.height.toFloat() } ?: 0f) +
            (attachmentLayout?.let { 2f + it.height.toFloat() } ?: 0f)
        val codeH = codeLayout?.height?.toFloat() ?: 0f
        val contentH = maxOf(timeH, projectH, codeH, textPaint(9f, C.textDark).lineHeight)
        // Only the final row of a multi-entry day needs space for the addition.
        val subtotalMinutes = if (sameDay) meta?.displayedDayTotal else null
        val height = 4f + contentH + 4f + 0.5f +
            (if (subtotalMinutes != null) DAY_FOOTER_HEIGHT else 0f)

        return RowLayout(
            height, sameDay,
            line1, line1Paint, line2, line2Paint,
            projectLayout, attachmentLayout,
            codeLayout = codeLayout,
            hoursText = hoursText, hoursPaint = hoursPaint,
            balanceText = balanceText, balancePaint = balancePaint,
            meta = meta, subtotalMinutes = subtotalMinutes,
            overnightLayout = overnightLayout,
        )
    }

    private fun drawDate(canvas: Canvas, date: String, x: Float, top: Float) {
        val (wd, ds) = formatDateParts(date)
        canvas.drawTextTop(wd, x, top, textPaint(9f, C.textBlack, bold = true))
        canvas.drawTextTop(ds, x + 18f, top, textPaint(9f, C.textMedium))
    }

    private fun drawRow(
        canvas: Canvas,
        top: Float,
        row: RowLayout,
        e: Entry,
        firstOnPage: Boolean,
        background: ReportTableRow.Background,
        showCode: Boolean,
        showBalance: Boolean,
        xDate: Float,
        xTime: Float,
        xProject: Float,
        codeLeft: Float,
        hoursRight: Float,
        balanceRight: Float,
    ) {
        val bg = when {
            background == ReportTableRow.Background.ON_CALL -> C.bgOnCall
            e.type == EntryType.PUBLIC_HOLIDAY -> C.bgBlueLight
            background == ReportTableRow.Background.DEFAULT && row.meta?.isEvenDay == true -> C.bgZebra
            else -> null
        }
        if (bg != null) {
            canvas.drawRect(PAD_L, top, CONTENT_RIGHT, top + row.height, fillPaint(bg))
        }

        val contentTop = top + 4f

        // Datum (nur erste Zeile des Tages)
        if (!row.sameDay || firstOnPage) {
            drawDate(canvas, e.date, xDate, contentTop)
        }

        // Zeit
        row.timeLine1?.let { canvas.drawTextTop(it, xTime, contentTop, row.timeLine1Paint) }
        if (row.timeLine2 != null && row.timeLine2Paint != null) {
            canvas.drawTextTop(
                row.timeLine2, xTime,
                contentTop + row.timeLine1Paint.lineHeight + 1f,
                row.timeLine2Paint,
            )
        }

        // Projekt (+ Nächtigung + Anhänge)
        canvas.save()
        canvas.translate(xProject, contentTop)
        row.projectLayout.draw(canvas)
        var below = row.projectLayout.height.toFloat()
        row.overnightLayout?.let {
            canvas.translate(0f, below + 1.5f)
            it.draw(canvas)
            below = it.height.toFloat()
        }
        row.attachmentLayout?.let {
            canvas.translate(0f, below + 2f)
            it.draw(canvas)
        }
        canvas.restore()

        // Code
        if (showCode && row.codeLayout != null) {
            canvas.save()
            canvas.translate(codeLeft, contentTop)
            row.codeLayout.draw(canvas)
            canvas.restore()
        }

        // Stunden
        canvas.drawTextTopRight(row.hoursText, hoursRight, contentTop, row.hoursPaint)

        // Saldo
        if (showBalance && row.balanceText != null && row.balancePaint != null) {
            canvas.drawTextTopRight(row.balanceText, balanceRight, contentTop, row.balancePaint)
        }

        // The subtotal is part of the final row, so a page break never orphans it.
        row.subtotalMinutes?.let { minutes ->
            val ruleY = top + row.height - DAY_FOOTER_HEIGHT
            val paint = textPaint(9f, C.textBlack, bold = true)
            canvas.drawLine(hoursRight - COL_HOURS, ruleY, hoursRight, ruleY, linePaint(C.borderDark, 0.75f))
            canvas.drawTextTopRight(formatTime(minutes), hoursRight, ruleY + 3f, paint)
        }
    }

    // ─── Zusammenfassung (Summary-Komponente) ───────────────────────
    // canvas == null → nur Höhe messen (wrap=false-Emulation).

    private fun drawSummary(
        canvas: Canvas?,
        top: Float,
        input: ReportPdfInput,
        showTargetTime: Boolean,
        showBalance: Boolean,
        showOvertimeSplit: Boolean,
        vacation: VacationBalance?,
        account: OvertimeAccountMonth?,
    ): Float {
        val stats = input.stats
        val simpleMode = input.userData?.simpleMode == true
        val showSollSection = !simpleMode && showTargetTime
        val showSaldoSection = !simpleMode && showBalance
        val overtimeVisible = showOvertimeSplit &&
            (stats.overtimeSplit.mehrarbeit > 0 || stats.overtimeSplit.ueberstunden > 0)

        val pad = 8f
        val boxLeft = PAD_L
        val boxRight = CONTENT_RIGHT
        val innerLeft = boxLeft + pad
        val innerRight = boxRight - pad
        val innerWidth = innerRight - innerLeft
        val colWidth = innerWidth / 2f
        val leftColRight = innerLeft + colWidth - 12f // paddingRight 12
        val rightColLeft = innerLeft + colWidth

        val titlePaint = textPaint(7.5f, C.textMedium, bold = true, letterSpacingPt = 0.4f)

        var yy = top + pad

        // Titel mit Trennlinie
        canvas?.drawTextTop(t("reports.summary.title").uppercase(javaLocale), innerLeft, yy, titlePaint)
        yy += titlePaint.lineHeight + 2f
        canvas?.drawLine(innerLeft, yy, innerRight, yy, linePaint(C.borderLight, 0.5f))
        yy += 0.5f + 4f

        val gridTop = yy

        fun sumRow(
            canvasRef: Canvas?,
            rowTop: Float,
            left: Float,
            right: Float,
            label: String,
            value: String,
            labelColor: Int = C.textDark,
            valueColor: Int = C.textDark,
            valueBold: Boolean = true,
            size: Float = 8f,
            bothBold: Boolean = false,
        ): Float {
            val lp = textPaint(size, labelColor, bold = bothBold)
            val vp = textPaint(size, valueColor, bold = valueBold || bothBold)
            canvasRef?.drawTextTop(label, left, rowTop, lp)
            canvasRef?.drawTextTopRight(value, right, rowTop, vp)
            return lp.lineHeight
        }

        // ── Linke Spalte: Kategorien ─────────────────────────────
        var leftY = gridTop
        leftY += sumRow(canvas, leftY, innerLeft, leftColRight, t("reports.summary.work"), formatTime(stats.work)) + 1f
        if (stats.holiday > 0) {
            leftY += sumRow(
                canvas, leftY, innerLeft, leftColRight, t("reports.summary.holidays"),
                formatTime(stats.holiday), C.textBlue, C.textBlue,
            ) + 1f
        }
        if (stats.vacation > 0) {
            leftY += sumRow(
                canvas, leftY, innerLeft, leftColRight, t("reports.summary.vacation"),
                formatTime(stats.vacation), C.textBlue, C.textBlue,
            ) + 1f
        }
        if (stats.timeComp > 0) {
            leftY += sumRow(
                canvas, leftY, innerLeft, leftColRight, t("reports.summary.timeComp"),
                formatTime(stats.timeComp), C.textPurple, C.textPurple,
            ) + 1f
        }
        if (stats.sick > 0) {
            leftY += sumRow(
                canvas, leftY, innerLeft, leftColRight, t("reports.summary.sickness"),
                formatTime(stats.sick), C.textRed, C.textRed,
            ) + 1f
        }
        // Nächtigungen zählen Tage, nicht Einträge (zwei Baustellen, eine Nacht)
        val overnights = input.entries.filter { it.overnight }.map { it.date }.distinct().size
        if (!simpleMode && overnights > 0) {
            leftY += sumRow(
                canvas, leftY, innerLeft, leftColRight, t("reports.summary.overnights"),
                overnights.toString(), C.textPurple, C.textPurple,
            ) + 1f
        }

        // ── Rechte Spalte: Gesamtwerte ───────────────────────────
        var rightY = gridTop
        rightY += sumRow(
            canvas, rightY, rightColLeft, innerRight,
            t(if (simpleMode) "dashboard.total" else "reports.summary.totalActual"), formatTime(stats.totalIst),
        ) + 2f
        canvas?.drawLine(rightColLeft, rightY, innerRight, rightY, linePaint(C.borderLight, 0.5f, dashed = true))
        rightY += 0.5f + 2f
        if (showSollSection) {
            rightY += sumRow(
                canvas, rightY, rightColLeft, innerRight,
                t("reports.summary.targetTime"), formatTime(stats.totalTarget),
                C.textMedium, C.textMedium, valueBold = false,
            ) + 1f
        }
        if (showSaldoSection) {
            rightY += 3f
            rightY += sumRow(
                canvas, rightY, rightColLeft, innerRight,
                t("reports.summary.balance"), formatSignedTime(stats.totalSaldo),
                C.textBlack, if (stats.totalSaldo >= 0) C.textGreen else C.textRed,
                size = 9f, bothBold = true,
            )
        }
        if (overtimeVisible) {
            rightY += 4f
            canvas?.drawLine(rightColLeft, rightY, innerRight, rightY, linePaint(C.borderLight, 0.5f, dashed = true))
            rightY += 0.5f + 2f
            if (stats.overtimeSplit.mehrarbeit > 0) {
                rightY += sumRow(
                    canvas, rightY, rightColLeft, innerRight,
                    t("reports.summary.extraHours"), formatTime(stats.overtimeSplit.mehrarbeit),
                    C.textBlue, C.textBlue,
                ) + 1f
            }
            if (stats.overtimeSplit.ueberstunden > 0) {
                rightY += sumRow(
                    canvas, rightY, rightColLeft, innerRight,
                    t("reports.summary.overtime"), formatTime(stats.overtimeSplit.ueberstunden),
                    C.textPurple, C.textPurple,
                ) + 1f
            }
        }

        yy = maxOf(leftY, rightY)

        // ── Fahrtzeit-Fußzeile ───────────────────────────────────
        if (stats.drive > 0) {
            yy += 3f
            canvas?.drawLine(innerLeft, yy, innerRight, yy, linePaint(C.borderLight, 0.5f))
            yy += 0.5f + 2f
            val drivePaint = textPaint(7.5f, C.textLight, italic = true)
            canvas?.drawTextTop(t("reports.summary.driveUnpaid"), innerLeft, yy, drivePaint)
            canvas?.drawTextTopRight(formatTime(stats.drive), innerRight, yy, drivePaint)
            yy += drivePaint.lineHeight
        }

        // ── Zeitausgleichskonto ──────────────────────────────────
        if (account != null) {
            yy += 4f
            canvas?.drawLine(innerLeft, yy, innerRight, yy, linePaint(C.borderLight, 0.5f))
            yy += 0.5f + 3f
            val headingPaint = textPaint(7f, C.textMedium, bold = true, letterSpacingPt = 0.3f)
            canvas?.drawTextTop(t("reports.overtimeAccount.title").uppercase(javaLocale), innerLeft, yy, headingPaint)
            yy += headingPaint.lineHeight + 2f
            // Laufender Monat: Stichtag statt "Monatsende" ausweisen
            val through = formatDateParts(account.evaluatedThrough.toString()).second
            yy += sumRow(
                canvas, yy, innerLeft, innerRight,
                t("reports.overtimeAccount.opening"), formatSignedTime(account.openingMinutes),
                C.textMedium, C.textBlack, size = 7.5f,
            ) + 1.5f
            yy += sumRow(
                canvas, yy, innerLeft, innerRight,
                if (account.isComplete) t("reports.overtimeAccount.balance")
                else t("reports.overtimeAccount.balanceUntil", "date" to through),
                formatSignedTime(account.balanceMinutes),
                C.textMedium, C.textBlack, size = 7.5f,
            ) + 1.5f
            // Im Saldo enthalten — getrennt ausgewiesen, damit es nicht wie ZA wirkt
            if (account.missingDayMinutes > 0) {
                yy += sumRow(
                    canvas, yy, innerLeft, innerRight,
                    t("reports.overtimeAccount.missingDays"), formatSignedTime(-account.missingDayMinutes),
                    C.textMedium, C.textRed, size = 7.5f,
                ) + 1.5f
            }
            yy += sumRow(
                canvas, yy, innerLeft, innerRight,
                t("reports.overtimeAccount.timeComp"), formatSignedTime(-account.timeCompMinutes),
                C.textMedium, C.textPurple, size = 7.5f,
            ) + 1.5f
            if (account.payoutMinutes > 0) {
                yy += sumRow(
                    canvas, yy, innerLeft, innerRight,
                    t("reports.overtimeAccount.payout"), formatSignedTime(-account.payoutMinutes),
                    C.textMedium, C.textBlack, size = 7.5f,
                ) + 1.5f
            }
            yy += sumRow(
                canvas, yy, innerLeft, innerRight,
                if (account.isComplete) t("reports.overtimeAccount.closing")
                else t("reports.overtimeAccount.closingAt", "date" to through),
                formatSignedTime(account.closingMinutes),
                C.textBlack, if (account.closingMinutes >= 0) C.textGreen else C.textRed,
                size = 7.5f, bothBold = true,
            )
        }

        // ── Urlaubsbilanz ────────────────────────────────────────
        if (vacation != null) {
            yy += 4f
            canvas?.drawLine(innerLeft, yy, innerRight, yy, linePaint(C.borderLight, 0.5f))
            yy += 0.5f + 3f
            fun days(halfDays: Int): String = formatHalfDays(halfDays, i18n.language) + " " +
                t(if (halfDays == 2 || halfDays == -2) "reports.vacationBalance.day" else "reports.vacationBalance.days")
            val opening = vacation.opening
            yy += sumRow(
                canvas, yy, innerLeft, innerRight,
                if (opening == null) t("reports.vacationBalance.allowance") else
                    t("settings.calc.vacationOpening.reportOpening", "date" to formatDateParts(opening.date).second),
                days(opening?.remainingHalfDays ?: (vacation.allowanceDays * 2)),
                C.textMedium, C.textBlack, size = 7.5f,
            ) + 1.5f
            if (opening == null && vacation.carryoverDays != 0) {
                val label = if (vacation.carryoverDays > 0) {
                    t("reports.vacationBalance.carryoverPositive")
                } else {
                    t("reports.vacationBalance.carryoverNegative")
                }
                val value = (if (vacation.carryoverDays > 0) "+" else "") + days(vacation.carryoverDays * 2)
                yy += sumRow(canvas, yy, innerLeft, innerRight, label, value, C.textMedium, C.textBlack, size = 7.5f) + 1.5f
            }
            // Stichtag Monatsende: später im Jahr geplanter Urlaub zählt noch nicht
            val monthEnd = formatDateParts(vacation.month.atEndOfMonth().toString()).second
            yy += sumRow(
                canvas, yy, innerLeft, innerRight,
                if (opening == null) t("reports.vacationBalance.used", "year" to vacation.month.year, "date" to monthEnd)
                else t("settings.calc.vacationOpening.reportUsed", "date" to monthEnd),
                days(vacation.usedHalfDays - vacation.usedThroughOpeningHalfDays),
                C.textMedium, C.textBlack, size = 7.5f,
            ) + 1.5f
            yy += sumRow(
                canvas, yy, innerLeft, innerRight,
                t("reports.vacationBalance.remaining"), days(vacation.remainingHalfDays),
                C.textBlack, if (vacation.remainingHalfDays >= 0) C.textGreen else C.textRed,
                size = 7.5f, bothBold = true,
            )
        }

        // Box-Hintergrund + Rahmen zeichnet der Aufrufer VOR dem Text —
        // dafür läuft diese Funktion zweiphasig (canvas==null misst nur).
        yy += pad
        return yy - top
    }

    // ─── Notiz-Block ────────────────────────────────────────────────

    private fun drawNote(canvas: Canvas?, top: Float, note: String): Float {
        val titlePaint = textPaint(8f, C.textMedium, bold = true)
        val notePaint = textPaint(8.5f, C.textDark)
        val layout = staticLayout(note, notePaint, CONTENT_RIGHT - PAD_L, spacingMult = 1.2f)

        var yy = top
        canvas?.drawLine(PAD_L, yy, CONTENT_RIGHT, yy, linePaint(C.borderLight, 1f, dashed = true))
        yy += 1f + 8f
        canvas?.drawTextTop(t("reports.notesTitle").uppercase(javaLocale), PAD_L, yy, titlePaint)
        yy += titlePaint.lineHeight + 4f
        if (canvas != null) {
            canvas.save()
            canvas.translate(PAD_L, yy)
            layout.draw(canvas)
            canvas.restore()
        }
        yy += layout.height
        return yy - top
    }
}
