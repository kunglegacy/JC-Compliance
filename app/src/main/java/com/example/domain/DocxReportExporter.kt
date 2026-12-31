package com.example.domain

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.data.local.AcademicWeekEngine
import com.example.data.model.ComplianceReport
import com.example.data.model.ReportScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Generates an official A4 Landscape Word (.docx) document matching Compliance Web's
 * 6-column institutional report format (DATE | NAME | CLASS | SUBJECT | EXCEPTIONS | EFFECTS).
 */
object DocxReportExporter {

    private fun xmlEscape(raw: String?): String {
        if (raw.isNullOrEmpty()) return "-"
        return buildString(raw.length + 16) {
            for (ch in raw) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    '\u0000', '\u0001', '\u0002', '\u0003', '\u0004', '\u0005', '\u0006', '\u0007',
                    '\u0008', '\u000B', '\u000C', '\u000E', '\u000F' -> Unit
                    else -> append(ch)
                }
            }
        }
    }

    suspend fun exportAndShare(
        context: Context,
        reports: List<ComplianceReport>,
        scope: ReportScope,
        term: String,
        dateLabel: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { if (!exists()) mkdirs() }
            val safeScope = scope.key.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val safeTerm = term.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val outFile = File(exportDir, "JCBest_Compliance_${safeScope}_${safeTerm}.docx")

            val seenCount = reports.count { it.isSeen }
            val unseenCount = reports.size - seenCount
            val termDisplay = if (term == "ALL") "All Terms" else term

            ZipOutputStream(FileOutputStream(outFile)).use { zos ->
                writeEntry(zos, "[Content_Types].xml", contentTypesXml())
                writeEntry(zos, "_rels/.rels", rootRelsXml())
                writeEntry(zos, "word/_rels/document.xml.rels", documentRelsXml())
                writeEntry(zos, "word/styles.xml", stylesXml())
                writeEntry(
                    zos,
                    "word/document.xml",
                    buildDocumentXml(
                        reports = reports,
                        scopeLabel = scope.label,
                        termLabel = termDisplay,
                        dateLabel = dateLabel,
                        seenCount = seenCount,
                        unseenCount = unseenCount
                    )
                )
            }

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "JC-Best Compliance Report (${scope.label} - $termDisplay)")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, "Export Official Word (.docx) Report").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            outFile
        }
    }

    private fun writeEntry(zos: ZipOutputStream, name: String, content: String) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun contentTypesXml(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
          <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
        </Types>
    """.trimIndent()

    private fun rootRelsXml(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
        </Relationships>
    """.trimIndent()

    private fun documentRelsXml(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
        </Relationships>
    """.trimIndent()

    private fun stylesXml(): String = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:docDefaults>
            <w:rPrDefault>
              <w:rPr>
                <w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/>
                <w:sz w:val="20"/>
              </w:rPr>
            </w:rPrDefault>
          </w:docDefaults>
        </w:styles>
    """.trimIndent()

    private fun buildDocumentXml(
        reports: List<ComplianceReport>,
        scopeLabel: String,
        termLabel: String,
        dateLabel: String,
        seenCount: Int,
        unseenCount: Int
    ): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")

        // Title
        sb.append(
            paragraphXml(
                text = "JC-BEST SCHOOLS INTERNATIONAL — DIRECTORATE QUALITY ASSURANCE",
                bold = true,
                sizeHalfPt = 28,
                colorHex = "0F172A"
            )
        )
        sb.append(
            paragraphXml(
                text = "Official Compliance Audit Report • Scope: $scopeLabel • $termLabel • Period: $dateLabel",
                bold = false,
                sizeHalfPt = 20,
                colorHex = "334155"
            )
        )
        sb.append(
            paragraphXml(
                text = "Total Records: ${reports.size} | Reviewed (Seen): $seenCount | Pending Review (Unseen): $unseenCount | Generated: ${AcademicWeekEngine.todayIso()}",
                bold = false,
                sizeHalfPt = 18,
                colorHex = "475569"
            )
        )

        // 6-Column Table
        sb.append("""<w:tbl><w:tblPr><w:tblW w:w="15000" w:type="dxa"/><w:tblBorders>""")
        listOf("top", "left", "bottom", "right", "insideH", "insideV").forEach { edge ->
            sb.append("""<w:$edge w:val="single" w:sz="4" w:space="0" w:color="CBD5E1"/>""")
        }
        sb.append("""</w:tblBorders></w:tblPr>""")

        // Header Row
        val headers = listOf(
            "DATE" to 1500,
            "NAME" to 2400,
            "CLASS" to 1600,
            "SUBJECT" to 1800,
            "EXCEPTIONS" to 4100,
            "EFFECTS" to 3600
        )
        sb.append("<w:tr>")
        headers.forEach { (title, width) ->
            sb.append(cellXml(title, width, fillHex = "1E3A8A", textColorHex = "FFFFFF", bold = true))
        }
        sb.append("</w:tr>")

        if (reports.isEmpty()) {
            sb.append("<w:tr>")
            sb.append(cellXml("-", 1500))
            sb.append(cellXml("No exceptions recorded for selected scope", 2400))
            sb.append(cellXml("-", 1600))
            sb.append(cellXml("-", 1800))
            sb.append(cellXml("-", 4100))
            sb.append(cellXml("-", 3600))
            sb.append("</w:tr>")
        } else {
            reports.forEachIndexed { index, r ->
                val fill = if (index % 2 == 1) "F8FAFC" else "FFFFFF"
                val name = r.staffName?.takeIf { it.isNotBlank() }
                    ?: r.assignedLocation?.takeIf { it.isNotBlank() }
                    ?: r.division
                val cls = r.className?.takeIf { it.isNotBlank() } ?: "-"
                val subj = r.subject?.takeIf { it.isNotBlank() } ?: r.category.ifBlank { "-" }
                val exc = "${r.complianceCheck}: ${r.exceptionText}".trim()
                val eff = r.effectText.ifBlank { "-" }

                sb.append("<w:tr>")
                sb.append(cellXml(r.incidentDate.take(10), 1500, fillHex = fill))
                sb.append(cellXml(name, 2400, fillHex = fill, bold = true))
                sb.append(cellXml(cls, 1600, fillHex = fill))
                sb.append(cellXml(subj, 1800, fillHex = fill))
                sb.append(cellXml(exc, 4100, fillHex = fill))
                sb.append(cellXml(eff, 3600, fillHex = fill))
                sb.append("</w:tr>")
            }
        }

        sb.append("</w:tbl>")

        // Landscape A4 Section Properties
        sb.append(
            """<w:sectPr><w:pgSz w:w="16838" w:h="11906" w:orient="landscape"/>""" +
                """<w:pgMar w:top="720" w:right="720" w:bottom="720" w:left="720" w:header="360" w:footer="360" w:gutter="0"/></w:sectPr>"""
        )
        sb.append("</w:body></w:document>")
        return sb.toString()
    }

    private fun paragraphXml(
        text: String,
        bold: Boolean = false,
        sizeHalfPt: Int = 18,
        colorHex: String = "0F172A"
    ): String {
        val bTag = if (bold) "<w:b/>" else ""
        return """<w:p><w:r><w:rPr>$bTag<w:color w:val="$colorHex"/><w:sz w:val="$sizeHalfPt"/></w:rPr><w:t xml:space="preserve">${xmlEscape(text)}</w:t></w:r></w:p>"""
    }

    private fun cellXml(
        text: String,
        widthDxa: Int,
        fillHex: String = "FFFFFF",
        textColorHex: String = "0F172A",
        bold: Boolean = false
    ): String {
        val bTag = if (bold) "<w:b/>" else ""
        return """<w:tc><w:tcPr><w:tcW w:w="$widthDxa" w:type="dxa"/><w:shd w:val="clear" w:color="auto" w:fill="$fillHex"/></w:tcPr>""" +
            """<w:p><w:r><w:rPr>$bTag<w:color w:val="$textColorHex"/><w:sz w:val="18"/></w:rPr><w:t xml:space="preserve">${xmlEscape(text)}</w:t></w:r></w:p></w:tc>"""
    }
}
