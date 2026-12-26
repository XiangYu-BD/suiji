package com.autoledger.suiji.domain

import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.ClassificationSource
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.parseYuanToCents
import net.lingala.zip4j.ZipFile
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

data class XiaomiBillRow(
    val timestampMillis: Long,
    val majorCategory: String,
    val subCategory: String,
    val direction: String,
    val note: String,
    val amountCents: Long
)

data class XiaomiImportSummary(
    val totalParsed: Int,
    val insertedCount: Int,
    val refundMatchedCount: Int,
    val createdCategoriesCount: Int,
    val skippedDuplicateCount: Int,
    val skippedZeroOrInvalidCount: Int
)

object XiaomiXlsxParser {

    private val dateFormats = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm:ss")
    )

    fun extractXlsxBytesFromEncryptedZip(zipFile: File, password: String): ByteArray {
        val zf = ZipFile(zipFile)
        if (zf.isEncrypted) {
            if (password.isBlank()) {
                error("该 ZIP 文件已加密，请输入小米钱包导出记录中的 6 位解压密码")
            }
            zf.setPassword(password.trim().toCharArray())
        }
        val targetHeader = zf.fileHeaders.firstOrNull {
            !it.isDirectory && it.fileName.lowercase().endsWith(".xlsx")
        } ?: error("压缩包内未找到 .xlsx 小米账单文件")

        return zf.getInputStream(targetHeader).use { it.readBytes() }
    }

    fun parseXlsx(xlsxBytes: ByteArray, zoneId: ZoneId = ZoneId.systemDefault()): Pair<List<XiaomiBillRow>, Int> {
        var sharedStringsXml: ByteArray? = null
        var sheetXml: ByteArray? = null

        ZipInputStream(ByteArrayInputStream(xlsxBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                when {
                    entry.name == "xl/sharedStrings.xml" -> sharedStringsXml = zis.readBytes()
                    entry.name == "xl/worksheets/sheet1.xml" -> sheetXml = zis.readBytes()
                    sheetXml == null && entry.name.startsWith("xl/worksheets/sheet") && entry.name.endsWith(".xml") ->
                        sheetXml = zis.readBytes()
                }
                zis.closeEntry()
            }
        }

        val sheetBytes = sheetXml ?: error("无效的 .xlsx 文件：缺少工作表数据")
        val sharedStrings = sharedStringsXml?.let { parseSharedStrings(ByteArrayInputStream(it)) } ?: emptyList()

        val dbf = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val doc = dbf.newDocumentBuilder().parse(ByteArrayInputStream(sheetBytes))
        val rowNodes = doc.getElementsByTagNameNS("*", "row")

        val rawTable = ArrayList<Map<String, String>>(rowNodes.length)
        for (i in 0 until rowNodes.length) {
            val rowEl = rowNodes.item(i) as? Element ?: continue
            val cellNodes = rowEl.getElementsByTagNameNS("*", "c")
            val cells = HashMap<String, String>()
            for (j in 0 until cellNodes.length) {
                val cellEl = cellNodes.item(j) as? Element ?: continue
                val ref = cellEl.getAttribute("r")
                val col = ref.takeWhile { it.isLetter() }.uppercase()
                if (col.isEmpty()) continue
                val type = cellEl.getAttribute("t")
                val value = extractCellValue(cellEl, type, sharedStrings)
                cells[col] = value.trim()
            }
            if (cells.isNotEmpty()) rawTable.add(cells)
        }

        val headerIndex = rawTable.indexOfFirst { row ->
            row.values.any { it.contains("账单日期") } && row.values.any { it.contains("金额") }
        }
        if (headerIndex < 0) {
            error("未识别到小米记账表头（需要包含“账单日期”与“金额”列）")
        }

        val headerRow = rawTable[headerIndex]
        val colDate = findColKey(headerRow, "账单日期", "日期") ?: "A"
        val colMajor = findColKey(headerRow, "记账分类") ?: "B"
        val colSub = findColKey(headerRow, "分类子类") ?: "C"
        val colDir = findColKey(headerRow, "收支类型") ?: "D"
        val colNote = findColKey(headerRow, "备注") ?: "E"
        val colAmount = findColKey(headerRow, "金额") ?: "F"

        val rows = ArrayList<XiaomiBillRow>()
        var skipped = 0

        for (i in (headerIndex + 1) until rawTable.size) {
            val map = rawTable[i]
            val ts = parseDateMillis(map[colDate].orEmpty(), zoneId)
            val cents = parseYuanToCents(map[colAmount].orEmpty())
            if (ts == null || cents == null || cents <= 0L) {
                skipped++
                continue
            }
            rows.add(
                XiaomiBillRow(
                    timestampMillis = ts,
                    majorCategory = map[colMajor].orEmpty().trim(),
                    subCategory = map[colSub].orEmpty().trim(),
                    direction = map[colDir].orEmpty().trim(),
                    note = map[colNote].orEmpty().trim(),
                    amountCents = cents
                )
            )
        }

        return rows to skipped
    }

    private fun parseSharedStrings(input: InputStream): List<String> {
        val dbf = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = dbf.newDocumentBuilder().parse(input)
        val siNodes = doc.getElementsByTagNameNS("*", "si")
        val list = ArrayList<String>(siNodes.length)
        for (i in 0 until siNodes.length) {
            val si = siNodes.item(i) as? Element ?: continue
            val tNodes = si.getElementsByTagNameNS("*", "t")
            val sb = StringBuilder()
            for (j in 0 until tNodes.length) {
                sb.append(tNodes.item(j).textContent.orEmpty())
            }
            list.add(sb.toString())
        }
        return list
    }

    private fun extractCellValue(cellEl: Element, type: String, sharedStrings: List<String>): String {
        return when (type) {
            "s" -> {
                val idx = cellEl.getElementsByTagNameNS("*", "v").item(0)?.textContent?.trim()?.toIntOrNull()
                if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
            }
            "inlineStr" -> {
                val tNodes = cellEl.getElementsByTagNameNS("*", "t")
                buildString {
                    for (i in 0 until tNodes.length) {
                        append(tNodes.item(i).textContent.orEmpty())
                    }
                }
            }
            else -> cellEl.getElementsByTagNameNS("*", "v").item(0)?.textContent.orEmpty()
        }
    }

    private fun findColKey(header: Map<String, String>, vararg names: String): String? {
        for (name in names) {
            header.entries.firstOrNull { it.value == name || it.value.contains(name) }?.let { return it.key }
        }
        return null
    }

    private fun parseDateMillis(raw: String, zoneId: ZoneId): Long? {
        val clean = raw.trim()
        for (fmt in dateFormats) {
            val parsed = runCatching { LocalDateTime.parse(clean, fmt) }.getOrNull()
            if (parsed != null) return parsed.atZone(zoneId).toInstant().toEpochMilli()
        }
        return null
    }
}

class XiaomiBillImporter(
    private val storage: LedgerStorage,
    private val createCategory: suspend (CategoryEntity) -> Long
) {
    private val palette = listOf(
        "#1E6BF1", "#00897B", "#FF7043", "#43A047",
        "#5C6BC0", "#EC407A", "#039BE5", "#AB47BC", "#FB8C00", "#8D6E63"
    )

    suspend fun importXlsxBytes(xlsxBytes: ByteArray): XiaomiImportSummary {
        val (rows, skippedZero) = XiaomiXlsxParser.parseXlsx(xlsxBytes)
        if (rows.isEmpty()) {
            return XiaomiImportSummary(0, 0, 0, 0, 0, skippedZero)
        }

        // 按时间正序处理，确保历史原支出先入库、后续退款能自动匹配冲抵
        val ordered = rows.sortedBy { it.timestampMillis }
        val activeCategories = storage.getActiveCategories().toMutableList()
        var createdCatCount = 0
        var inserted = 0
        var refundMatched = 0
        var skippedDup = 0

        suspend fun resolveOrCreateCategory(major: String, sub: String, txType: TransactionType): Long? {
            if (txType != TransactionType.EXPENSE && txType != TransactionType.INCOME) return null
            val targetName = sub.ifBlank { major }.ifBlank {
                if (txType == TransactionType.INCOME) "其他收入" else "其他支出"
            }
            val typeStr = txType.name

            // 1. 精确匹配现有分类（忽略大小写）
            activeCategories.firstOrNull {
                it.type == typeStr && it.name.equals(targetName, ignoreCase = true)
            }?.let { return it.id }

            // 2. 常见同义归并（如小米“API/api”优先建/复用用户习惯名，其他保持原样自动建分类）
            val newCat = CategoryEntity(
                name = targetName,
                type = typeStr,
                colorHex = palette[(activeCategories.size + createdCatCount) % palette.size],
                aiDescription = listOf(major, sub).filter { it.isNotBlank() }.distinct().joinToString(" / "),
                sortOrder = 40 + createdCatCount
            )
            val newId = createCategory(newCat)
            activeCategories.add(newCat.copy(id = newId))
            createdCatCount++
            return newId
        }

        for (row in ordered) {
            val isRefund = row.majorCategory.contains("退款") || row.subCategory.contains("退款")
            val isTransfer = row.majorCategory == "转账" || row.subCategory.contains("转账") || row.majorCategory == "还款"

            val txType = when {
                isRefund -> TransactionType.REFUND
                isTransfer -> TransactionType.TRANSFER
                row.direction.contains("收入") -> TransactionType.INCOME
                else -> TransactionType.EXPENSE
            }

            // 防重：±1 分钟内同金额同类型已存在则跳过
            val dup = storage.findRecentSameAmount(
                amountCents = row.amountCents,
                type = txType.name,
                minTime = row.timestampMillis - 60_000L,
                maxTime = row.timestampMillis + 60_000L
            ).firstOrNull()
            if (dup != null) {
                skippedDup++
                continue
            }

            if (txType == TransactionType.REFUND) {
                val candidates = storage.findRefundCandidates(
                    sinceMillis = row.timestampMillis - TransactionIngestionEngine.REFUND_LOOKBACK_DAYS_MS,
                    minRemainingCents = row.amountCents
                )
                val best = candidates.firstOrNull { it.remainingRefundableCents == row.amountCents }
                    ?: candidates.firstOrNull()

                if (best != null) {
                    val newRefunded = (best.refundedCents + row.amountCents).coerceAtMost(best.amountCents)
                    val nextStatus = if (newRefunded >= best.amountCents) {
                        TransactionStatus.FULLY_REFUNDED.name
                    } else {
                        TransactionStatus.PARTIALLY_REFUNDED.name
                    }
                    storage.updateTransaction(
                        best.copy(
                            refundedCents = newRefunded,
                            status = nextStatus,
                            updatedAtMillis = System.currentTimeMillis()
                        )
                    )
                    storage.insertTransaction(
                        TransactionEntity(
                            type = TransactionType.REFUND.name,
                            status = TransactionStatus.NORMAL.name,
                            amountCents = row.amountCents,
                            linkedTransactionId = best.id,
                            categoryId = best.categoryId,
                            paymentChannel = "小米导入",
                            sourceApp = "小米记账",
                            merchant = row.note.ifBlank { best.merchant },
                            itemSummary = "退款冲抵：${best.displayTitle}",
                            note = row.note,
                            timestampMillis = row.timestampMillis,
                            needsReview = false,
                            classificationSource = ClassificationSource.MANUAL.name,
                            mergedSources = "小米记账导入"
                        )
                    )
                    refundMatched++
                } else {
                    storage.insertTransaction(
                        TransactionEntity(
                            type = TransactionType.REFUND.name,
                            status = TransactionStatus.NORMAL.name,
                            amountCents = row.amountCents,
                            paymentChannel = "小米导入",
                            sourceApp = "小米记账",
                            merchant = row.note.ifBlank { "小米历史退款" },
                            itemSummary = row.note.ifBlank { "历史退款（未匹配原单）" },
                            timestampMillis = row.timestampMillis,
                            needsReview = true,
                            classificationSource = ClassificationSource.MANUAL.name,
                            mergedSources = "小米记账导入"
                        )
                    )
                    inserted++
                }
                continue
            }

            if (txType == TransactionType.TRANSFER) {
                storage.insertTransaction(
                    TransactionEntity(
                        type = TransactionType.TRANSFER.name,
                        status = TransactionStatus.EXCLUDED.name,
                        amountCents = row.amountCents,
                        paymentChannel = "小米导入",
                        sourceApp = "小米记账",
                        merchant = row.subCategory.ifBlank { row.majorCategory },
                        itemSummary = row.note.ifBlank { "小米历史转账（不计支出）" },
                        timestampMillis = row.timestampMillis,
                        needsReview = false,
                        classificationSource = ClassificationSource.MANUAL.name,
                        mergedSources = "小米记账导入"
                    )
                )
                inserted++
                continue
            }

            val catId = resolveOrCreateCategory(row.majorCategory, row.subCategory, txType)
            val cleanNote = row.note.takeIf { it != "消费" }.orEmpty()
            val titleFallback = row.subCategory.ifBlank { row.majorCategory }

            storage.insertTransaction(
                TransactionEntity(
                    type = txType.name,
                    status = TransactionStatus.NORMAL.name,
                    amountCents = row.amountCents,
                    categoryId = catId,
                    paymentChannel = "小米导入",
                    sourceApp = "小米记账",
                    merchant = cleanNote.take(40),
                    itemSummary = cleanNote.ifBlank { titleFallback },
                    note = if (row.majorCategory.isNotBlank() && row.subCategory.isNotBlank()) {
                        "小米原分类：${row.majorCategory}/${row.subCategory}"
                    } else {
                        ""
                    },
                    timestampMillis = row.timestampMillis,
                    needsReview = false,
                    aiConfidence = 1.0f,
                    classificationSource = ClassificationSource.MANUAL.name,
                    mergedSources = "小米记账导入"
                )
            )
            inserted++
        }

        return XiaomiImportSummary(
            totalParsed = rows.size,
            insertedCount = inserted,
            refundMatchedCount = refundMatched,
            createdCategoriesCount = createdCatCount,
            skippedDuplicateCount = skippedDup,
            skippedZeroOrInvalidCount = skippedZero
        )
    }
}
