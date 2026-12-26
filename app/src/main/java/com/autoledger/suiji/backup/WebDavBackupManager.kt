package com.autoledger.suiji.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.autoledger.suiji.SuijiApplication
import com.autoledger.suiji.data.BackupPayload
import com.autoledger.suiji.data.RoomLedgerStorage
import com.autoledger.suiji.data.model.WebDavSettings
import com.autoledger.suiji.data.model.formatYuan
import com.autoledger.suiji.data.prefs.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

class WebDavBackupManager(
    private val context: Context,
    private val storage: RoomLedgerStorage,
    private val settingsRepository: SettingsRepository
) {
    private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun scheduleAutoBackup(wifiOnly: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<WebDavSyncWorker>()
            .setConstraints(constraints)
            .setInitialDelay(25, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "suiji_webdav_sync",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    suspend fun testConnection(webDav: WebDavSettings): Result<String> = withContext(Dispatchers.IO) {
        if (webDav.url.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 NAS WebDAV 地址"))
        }
        val baseUrl = webDav.url.trim().trimEnd('/') + "/"
        val auth = if (webDav.username.isNotBlank()) Credentials.basic(webDav.username, webDav.password) else null

        runCatching {
            val req = Request.Builder()
                .url(baseUrl)
                .apply { if (auth != null) header("Authorization", auth) }
                .method("OPTIONS", null)
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful || resp.code == 404 || resp.code == 207) {
                    "NAS 连接正常（HTTP ${resp.code}）"
                } else {
                    error("连接失败 HTTP ${resp.code} ${resp.message}")
                }
            }
        }
    }

    suspend fun syncNow(): Result<String> = withContext(Dispatchers.IO) {
        val settings = settingsRepository.current().webDav
        if (settings.url.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("尚未配置 NAS WebDAV 地址"))
        }

        val payload = storage.getAllForBackup()
        val recentLogs = storage.getRecentCaptureLogs(200)
        val jsonContent = json.encodeToString(payload)
        val csvContent = buildCsv(payload)
        val debugLogsContent = buildDebugLogsText(recentLogs)

        val baseUrl = settings.url.trim().trimEnd('/')
        val auth = if (settings.username.isNotBlank()) Credentials.basic(settings.username, settings.password) else null
        val monthTag = DateTimeFormatter.ofPattern("yyyyMM")
            .withZone(ZoneId.systemDefault())
            .format(Instant.now())

        val result = runCatching {
            // 尝试创建目录（已存在返回 405/301 忽略即可）
            val mkcolReq = Request.Builder()
                .url("$baseUrl/")
                .apply { if (auth != null) header("Authorization", auth) }
                .method("MKCOL", ByteArray(0).toRequestBody(null))
                .build()
            runCatching { client.newCall(mkcolReq).execute().close() }

            uploadFile("$baseUrl/suiji_latest.json", jsonContent, "application/json; charset=utf-8", auth)
            uploadFile("$baseUrl/suiji_transactions_$monthTag.csv", csvContent, "text/csv; charset=utf-8", auth)
            uploadFile("$baseUrl/suiji_debug_logs.txt", debugLogsContent, "text/plain; charset=utf-8", auth)

            "已同步 ${payload.transactions.size} 笔账单及 ${recentLogs.size} 条调试日志至 NAS"
        }

        val now = System.currentTimeMillis()
        result.onSuccess { msg ->
            settingsRepository.updateWebDavSyncResult(now, msg)
        }.onFailure { err ->
            settingsRepository.updateWebDavSyncResult(now, "同步失败：${err.message ?: "网络异常"}")
        }
        result
    }

    suspend fun restoreFromNas(): Result<String> = withContext(Dispatchers.IO) {
        val settings = settingsRepository.current().webDav
        if (settings.url.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("尚未配置 NAS WebDAV 地址"))
        }
        val baseUrl = settings.url.trim().trimEnd('/')
        val auth = if (settings.username.isNotBlank()) Credentials.basic(settings.username, settings.password) else null

        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/suiji_latest.json")
                .apply { if (auth != null) header("Authorization", auth) }
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("拉取备份失败（HTTP ${resp.code}），请确认 NAS 上已有 suiji_latest.json")
                }
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) error("NAS 备份文件为空")
                val payload = json.decodeFromString<BackupPayload>(raw)
                storage.restoreFromBackup(payload)
                "已从 NAS 恢复 ${payload.transactions.size} 笔账单、${payload.categories.size} 个分类、${payload.creditCards.size} 张信用卡"
            }
        }
    }

    suspend fun exportLocalFiles(): Pair<File, File> = withContext(Dispatchers.IO) {
        val payload = storage.getAllForBackup()
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val jsonFile = File(exportDir, "suiji_backup.json")
        val csvFile = File(exportDir, "suiji_transactions.csv")
        jsonFile.writeText(json.encodeToString(payload), Charsets.UTF_8)
        csvFile.writeText(buildCsv(payload), Charsets.UTF_8)
        jsonFile to csvFile
    }

    private fun uploadFile(url: String, content: String, contentType: String, auth: String?) {
        val req = Request.Builder()
            .url(url)
            .apply { if (auth != null) header("Authorization", auth) }
            .put(content.toByteArray(Charsets.UTF_8).toRequestBody(contentType.toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 201 && resp.code != 204) {
                error("上传失败(${resp.code}): ${url.substringAfterLast('/')}")
            }
        }
    }

    fun buildCsv(payload: BackupPayload): String {
        val catMap = payload.categories.associateBy { it.id }
        val cardMap = payload.creditCards.associateBy { it.id }
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

        val sb = StringBuilder()
        // UTF-8 BOM 方便 Excel 直接打开不乱码
        sb.append('\uFEFF')
        sb.append("ID,时间,类型,状态,原始金额,已退金额,报销金额,报销状态,账面净支出,个人净支出,分类,标签,信用卡,支付渠道,来源APP,商户,商品摘要,合并来源,备注\n")
        for (tx in payload.transactions) {
            val row = listOf(
                tx.id.toString(),
                fmt.format(Instant.ofEpochMilli(tx.timestampMillis)),
                tx.type,
                tx.status,
                formatYuan(tx.amountCents, false),
                formatYuan(tx.refundedCents, false),
                formatYuan(tx.effectiveReimburseCents, false),
                tx.reimburseStatus,
                formatYuan(tx.netExpenseCents, false),
                formatYuan(tx.personalNetExpenseCents, false),
                catMap[tx.categoryId]?.name.orEmpty(),
                tx.tags,
                cardMap[tx.creditCardId]?.displayLabel ?: tx.paymentMethodDetail,
                tx.paymentChannel,
                tx.sourceApp,
                tx.merchant,
                tx.itemSummary,
                tx.mergedSources,
                tx.note
            ).joinToString(",") { escapeCsv(it) }
            sb.append(row).append('\n')
        }
        return sb.toString()
    }

    private fun buildDebugLogsText(logs: List<com.autoledger.suiji.data.db.CaptureLogEntity>): String {
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
        if (logs.isEmpty()) return "# Suiji Debug Capture Logs (empty)\n"
        return buildString {
            appendLine("# Suiji Capture Debug Logs (count=${logs.size}, generated=${fmt.format(Instant.now())})")
            appendLine()
            for (log in logs) {
                appendLine("=== [${fmt.format(Instant.ofEpochMilli(log.timestampMillis))}] ${log.appName} (${log.packageName}) [${log.channel}] -> ${log.outcome} ===")
                appendLine("Title  : ${log.title}")
                appendLine("Content: ${log.content}")
                appendLine("Detail : ${log.detail}${log.transactionId?.let { " (txId=$it)" }.orEmpty()}")
                appendLine()
            }
        }
    }

    private fun escapeCsv(value: String): String {
        val clean = value.replace("\r", " ").replace("\n", " ")
        return if (clean.contains(",") || clean.contains("\"")) {
            "\"${clean.replace("\"", "\"\"")}\""
        } else {
            clean
        }
    }
}

class WebDavSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): ListenableWorker.Result {
        val app = applicationContext as? SuijiApplication ?: return ListenableWorker.Result.failure()
        val settings = app.appGraph.settingsRepository.current()
        if (!settings.webDav.enabled || settings.webDav.url.isBlank()) {
            return ListenableWorker.Result.success()
        }
        return if (app.appGraph.webDavBackupManager.syncNow().isSuccess) {
            ListenableWorker.Result.success()
        } else {
            ListenableWorker.Result.retry()
        }
    }
}
