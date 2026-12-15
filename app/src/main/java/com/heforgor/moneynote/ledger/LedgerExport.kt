package com.heforgor.moneynote.ledger

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.io.Writer
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class ExportTrade(
    val day: Long, val minute: Int, val kind: TradeKind, val title: String, val amount: Long,
    val memo: String, val category: String, val subcategory: String, val asset: String,
    val outgoing: String, val incoming: String, val tags: String
)

internal data class ExportPeriod(
    val label: String, val first: LocalDate?, val last: LocalDate?, val all: Boolean = false
)

internal fun ledgerExportPeriods(month: YearMonth, trades: List<Trade>): List<ExportPeriod> {
    fun monthPeriod(label: String, value: YearMonth) = ExportPeriod(label, value.atDay(1), value.atEndOfMonth())
    fun yearPeriod(label: String, year: Int) = ExportPeriod(label, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
    return listOf(
        monthPeriod("월간", month), monthPeriod("전월", month.minusMonths(1)),
        yearPeriod("연간", month.year), yearPeriod("전년", month.year - 1),
        ExportPeriod("전체", trades.minOfOrNull { it.day }?.let(LocalDate::ofEpochDay),
            trades.maxOfOrNull { it.day }?.let(LocalDate::ofEpochDay), all = true)
    )
}

private const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

internal suspend fun writeLedgerAttachment(cacheDir: File, rows: List<ExportTrade>): File = withContext(Dispatchers.IO) {
    val directory = File(cacheDir, "ledger-exports").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - 86_400_000L
    directory.listFiles()?.filter { it.name.startsWith("MONEYNOTE-") && it.extension == "xlsx" &&
        it.lastModified() < cutoff }?.forEach { it.delete() }
    val file = File.createTempFile("MONEYNOTE-", ".xlsx", directory)
    try {
        file.outputStream().use { writeLedgerXlsx(it, rows) }
        file
    } catch (failure: Exception) {
        file.delete()
        throw failure
    }
}

internal fun ledgerAttachmentUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.ledger.photos", file)

internal fun gmailAttachmentIntent(uri: Uri): Intent = Intent(Intent.ACTION_SEND).apply {
    setPackage("com.google.android.gm")
    type = XLSX_MIME
    putExtra(Intent.EXTRA_SUBJECT, "편리한 가계부 - Excel")
    putExtra(Intent.EXTRA_STREAM, uri)
    clipData = ClipData.newRawUri("편리한 가계부 Excel", uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

private const val SHEET_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val OFFICE_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val PACKAGE_REL = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val TYPES_NS = "http://schemas.openxmlformats.org/package/2006/content-types"
private const val XML_HEAD = """<?xml version="1.0" encoding="UTF-8"?>"""
private const val TRANSACTIONS_PER_SHEET = 1_048_575
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT)
private val exportHeaders = listOf(
    "날짜", "시간", "거래 유형", "분류", "소분류", "자산", "출금 자산", "입금 자산", "내용", "금액", "태그", "거래 메모"
)

internal fun writeLedgerXlsx(output: OutputStream, rows: List<ExportTrade>) {
    val sheets = if (rows.isEmpty()) listOf(emptyList()) else rows.chunked(TRANSACTIONS_PER_SHEET)
    ZipOutputStream(output).use { zip ->
        fun part(path: String, write: Writer.() -> Unit) {
            zip.putNextEntry(ZipEntry(path))
            val writer = zip.writer(Charsets.UTF_8).buffered()
            writer.write(XML_HEAD)
            write(writer)
            writer.flush()
            zip.closeEntry()
        }

        part("[Content_Types].xml") {
            append("""<Types xmlns="$TYPES_NS"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
            append("""<Default Extension="xml" ContentType="application/xml"/>""")
            append("""<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""")
            append("""<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
            for (index in sheets.indices) {
                append("""<Override PartName="/xl/worksheets/sheet${index + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
            }
            append("</Types>")
        }
        part("_rels/.rels") {
            append("""<Relationships xmlns="$PACKAGE_REL"><Relationship Id="rId1" Type="$OFFICE_REL/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
        }
        part("xl/workbook.xml") {
            append("""<workbook xmlns="$SHEET_NS" xmlns:r="$OFFICE_REL"><sheets>""")
            for (index in sheets.indices) {
                val number = index + 1
                val name = if (number == 1) "거래" else "거래 $number"
                append("""<sheet name="$name" sheetId="$number" r:id="rId$number"/>""")
            }
            append("</sheets></workbook>")
        }
        part("xl/_rels/workbook.xml.rels") {
            append("""<Relationships xmlns="$PACKAGE_REL">""")
            for (index in sheets.indices) {
                val number = index + 1
                append("""<Relationship Id="rId$number" Type="$OFFICE_REL/worksheet" Target="worksheets/sheet$number.xml"/>""")
            }
            append("""<Relationship Id="rId${sheets.size + 1}" Type="$OFFICE_REL/styles" Target="styles.xml"/></Relationships>""")
        }
        part("xl/styles.xml") {
            append(
                """<styleSheet xmlns="$SHEET_NS">
                <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
                <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
                <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
                <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                <cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="3" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs>
                <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
                </styleSheet>""".trimIndent()
            )
        }
        sheets.forEachIndexed { index, sheet ->
            part("xl/worksheets/sheet${index + 1}.xml") {
                append("""<worksheet xmlns="$SHEET_NS"><sheetData><row r="1">""")
                exportHeaders.forEachIndexed { column, title -> appendTextCell(column, 1, title) }
                append("</row>")
                sheet.forEachIndexed { rowIndex, record ->
                    val number = rowIndex + 2
                    append("""<row r="$number">""")
                    val values = listOf(
                        LocalDate.ofEpochDay(record.day).toString(),
                        LocalTime.ofSecondOfDay(record.minute * 60L).format(timeFormat),
                        record.kind.label, record.category, record.subcategory, record.asset, record.outgoing,
                        record.incoming, record.title
                    )
                    values.forEachIndexed { column, value -> appendTextCell(column, number, value) }
                    append("""<c r="J$number" t="n" s="1"><v>${record.amount}</v></c>""")
                    appendTextCell(10, number, record.tags)
                    appendTextCell(11, number, record.memo)
                    append("</row>")
                }
                append("</sheetData></worksheet>")
            }
        }
    }
}

private val escapedExcelCode = Regex("_x[0-9a-fA-F]{4}_")

private fun Writer.appendTextCell(column: Int, row: Int, value: String) {
    append("""<c r="${'A' + column}$row" t="inlineStr"><is><t xml:space="preserve">""")
    // Keep user content as text, including leading '=' and literal Excel escape sequences.
    val text = value.replace(escapedExcelCode) { "_x005F_" + it.value.drop(1) }
    var offset = 0
    while (offset < text.length) {
        val code = text.codePointAt(offset)
        when (code) {
            '&'.code -> append("&amp;")
            '<'.code -> append("&lt;")
            '>'.code -> append("&gt;")
            13 -> append("&#13;")
            9, 10, in 0x20..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF ->
                append(text, offset, offset + Character.charCount(code))
        }
        offset += Character.charCount(code)
    }
    append("</t></is></c>")
}
