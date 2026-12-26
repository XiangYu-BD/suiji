package com.autoledger.suiji

import com.autoledger.suiji.data.db.AppDatabase
import com.autoledger.suiji.data.db.CaptureLogEntity
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CategoryRuleEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.TransactionStatus
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.domain.LedgerStorage
import com.autoledger.suiji.domain.XiaomiBillImporter
import com.autoledger.suiji.domain.XiaomiXlsxParser
import kotlinx.coroutines.test.runTest
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private class XiaomiTestStorage : LedgerStorage {
    val categories = AppDatabase.defaultCategories().mapIndexed { i, c -> c.copy(id = i + 1L) }.toMutableList()
    val transactions = mutableListOf<TransactionEntity>()
    private var nextTxId = 1L
    private var nextCatId = 100L

    fun addCategory(cat: CategoryEntity): Long {
        val id = nextCatId++
        categories.add(cat.copy(id = id))
        return id
    }

    override suspend fun getActiveCategories(): List<CategoryEntity> = categories
    override suspend fun getActiveCreditCards(): List<CreditCardEntity> = emptyList()
    override suspend fun getCategoryRules(): List<CategoryRuleEntity> = emptyList()
    override suspend fun incrementRuleHit(rule: CategoryRuleEntity) {}
    override suspend fun upsertRule(pattern: String, categoryId: Long, creditCardId: Long?) {}
    override suspend fun findRecentSameAmount(amountCents: Long, type: String, minTime: Long, maxTime: Long): List<TransactionEntity> =
        transactions.filter { it.amountCents == amountCents && it.type == type && it.timestampMillis in minTime..maxTime }

    override suspend fun findRefundCandidates(sinceMillis: Long, minRemainingCents: Long): List<TransactionEntity> =
        transactions.filter {
            it.type == TransactionType.EXPENSE.name &&
                it.status in setOf(TransactionStatus.NORMAL.name, TransactionStatus.PARTIALLY_REFUNDED.name) &&
                it.timestampMillis >= sinceMillis &&
                it.remainingRefundableCents >= minRemainingCents
        }

    override suspend fun getTransactionById(id: Long): TransactionEntity? = transactions.find { it.id == id }
    override suspend fun insertTransaction(entity: TransactionEntity): Long {
        val id = nextTxId++
        transactions.add(entity.copy(id = id))
        return id
    }

    override suspend fun updateTransaction(entity: TransactionEntity) {
        val i = transactions.indexOfFirst { it.id == entity.id }
        if (i >= 0) transactions[i] = entity
    }

    override suspend fun insertCaptureLog(log: CaptureLogEntity) {}
}

class XiaomiBillImporterTest {

    private fun buildSyntheticXiaomiXlsx(): ByteArray {
        val sheetXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="inlineStr"><is><t>账单日期</t></is></c>
                  <c r="B1" t="inlineStr"><is><t>记账分类</t></is></c>
                  <c r="C1" t="inlineStr"><is><t>分类子类</t></is></c>
                  <c r="D1" t="inlineStr"><is><t>收支类型</t></is></c>
                  <c r="E1" t="inlineStr"><is><t>备注</t></is></c>
                  <c r="F1" t="inlineStr"><is><t>金额</t></is></c>
                </row>
                <row r="2">
                  <c r="A2" t="inlineStr"><is><t>2026-12-24 19:14:05</t></is></c>
                  <c r="B2" t="inlineStr"><is><t>购物</t></is></c>
                  <c r="C2" t="inlineStr"><is><t>山姆</t></is></c>
                  <c r="D2" t="inlineStr"><is><t>支出</t></is></c>
                  <c r="E2" t="inlineStr"><is><t>消费</t></is></c>
                  <c r="F2" t="inlineStr"><is><t>107.6</t></is></c>
                </row>
                <row r="3">
                  <c r="A3" t="inlineStr"><is><t>2026-12-24 20:00:00</t></is></c>
                  <c r="B3" t="inlineStr"><is><t>退款</t></is></c>
                  <c r="C3" t="inlineStr"><is><t></t></is></c>
                  <c r="D3" t="inlineStr"><is><t>收入</t></is></c>
                  <c r="E3" t="inlineStr"><is><t>山姆退货</t></is></c>
                  <c r="F3" t="inlineStr"><is><t>107.6</t></is></c>
                </row>
                <row r="4">
                  <c r="A4" t="inlineStr"><is><t>2026-12-23 19:43:33</t></is></c>
                  <c r="B4" t="inlineStr"><is><t>交通</t></is></c>
                  <c r="C4" t="inlineStr"><is><t>骑行费</t></is></c>
                  <c r="D4" t="inlineStr"><is><t>支出</t></is></c>
                  <c r="E4" t="inlineStr"><is><t></t></is></c>
                  <c r="F4" t="inlineStr"><is><t>2.5</t></is></c>
                </row>
                <row r="5">
                  <c r="A5" t="inlineStr"><is><t>2026-12-23 12:00:00</t></is></c>
                  <c r="B5" t="inlineStr"><is><t>其他</t></is></c>
                  <c r="C5" t="inlineStr"><is><t></t></is></c>
                  <c r="D5" t="inlineStr"><is><t>支出</t></is></c>
                  <c r="E5" t="inlineStr"><is><t>0元测试</t></is></c>
                  <c r="F5" t="inlineStr"><is><t>0</t></is></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("xl/workbook.xml"))
            zos.write("<workbook/>".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zos.write(sheetXml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    @Test
    fun decryptZipAndImportXiaomiXlsxWithAutoCategoryAndRefundOffset() = runTest {
        val xlsxBytes = buildSyntheticXiaomiXlsx()

        // 构造加密 ZIP 验证 zip4j 解密流程
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "suiji_xiaomi_test_${System.currentTimeMillis()}").apply { mkdirs() }
        val rawXlsx = File(tmpDir, "sample.xlsx").apply { writeBytes(xlsxBytes) }
        val encZip = File(tmpDir, "sample.zip")
        try {
            val zf = ZipFile(encZip, "123456".toCharArray())
            val params = ZipParameters().apply {
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.ZIP_STANDARD
            }
            zf.addFile(rawXlsx, params)

            val extracted = XiaomiXlsxParser.extractXlsxBytesFromEncryptedZip(encZip, "123456")

            val storage = XiaomiTestStorage()
            val importer = XiaomiBillImporter(storage) { storage.addCategory(it) }
            val summary = importer.importXlsxBytes(extracted)

            assertEquals(3, summary.totalParsed)
            assertEquals(1, summary.skippedZeroOrInvalidCount)
            assertEquals(2, summary.insertedCount) // 山姆支出 + 骑行费支出
            assertEquals(1, summary.refundMatchedCount) // 退款冲抵山姆支出
            assertEquals(1, summary.createdCategoriesCount) // 自动创建“骑行费”分类

            assertTrue(storage.categories.any { it.name == "骑行费" })
            val sams = storage.transactions.first { it.amountCents == 10760L && it.type == TransactionType.EXPENSE.name }
            assertEquals(TransactionStatus.FULLY_REFUNDED.name, sams.status)
            assertEquals(0L, sams.netExpenseCents)

            // 重复导入同一文件应全部跳过
            val summary2 = importer.importXlsxBytes(extracted)
            assertEquals(0, summary2.insertedCount)
            assertEquals(3, summary2.skippedDuplicateCount)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
