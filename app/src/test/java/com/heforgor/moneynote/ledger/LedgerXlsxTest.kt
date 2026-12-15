package com.heforgor.moneynote.ledger

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class LedgerXlsxTest {
    @Test fun xlsxContainsOoxmlPartsAndNumericWonWithoutEvaluatingUserText() {
        val day = LocalDate.of(2026, 12, 15).toEpochDay()
        val expense = ExportTrade(day, 877, TradeKind.EXPENSE, "=커피 <특대>&", MAX_AMOUNT, "한글\n두 줄",
            "식비", "카페", "카드", "", "", "출장, 😀")
        val transfer = ExportTrade(day, 900, TradeKind.TRANSFER, "납부", 3000, "", "", "", "", "은행", "카드", "")
        val parts = unpack(listOf(expense, transfer))
        assertEquals(setOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml",
            "xl/_rels/workbook.xml.rels", "xl/styles.xml", "xl/worksheets/sheet1.xml"), parts.keys)
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val documents = parts.mapValues { parser.parse(ByteArrayInputStream(it.value)) }
        val sheet = documents.getValue("xl/worksheets/sheet1.xml")
        fun cell(address: String): Element {
            val cells = sheet.getElementsByTagName("c")
            return (0 until cells.length).map { cells.item(it) as Element }.single { it.getAttribute("r") == address }
        }
        assertEquals(3, sheet.getElementsByTagName("row").length)
        assertEquals(0, sheet.getElementsByTagName("f").length)
        assertEquals("2026-12-15", cell("A2").textContent)
        assertEquals("14:37", cell("B2").textContent)
        assertEquals("=커피 <특대>&", cell("I2").textContent)
        assertEquals("n", cell("J2").getAttribute("t"))
        assertEquals(MAX_AMOUNT.toString(), cell("J2").textContent)
        assertEquals("출장, 😀", cell("K2").textContent)
        assertEquals("한글\n두 줄", cell("L2").textContent)
        assertEquals("이체", cell("C3").textContent)
        assertEquals("은행", cell("G3").textContent)
        assertEquals("카드", cell("H3").textContent)
    }

    @Test fun emptyWorkbookKeepsColumnLabels() {
        val parts = unpack(emptyList())
        val sheet = parts.getValue("xl/worksheets/sheet1.xml").toString(Charsets.UTF_8)
        assertTrue(sheet.contains("금액"))
        assertFalse(sheet.contains("<row r=\"2\">"))
    }

    private fun unpack(rows: List<ExportTrade>): Map<String, ByteArray> {
        val bytes = ByteArrayOutputStream()
        writeLedgerXlsx(bytes, rows)
        return ZipInputStream(ByteArrayInputStream(bytes.toByteArray())).use { zip ->
            buildMap {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    put(entry.name, zip.readBytes())
                }
            }
        }
    }
}
