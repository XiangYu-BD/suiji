package com.autoledger.suiji.data

import androidx.room.withTransaction
import com.autoledger.suiji.data.db.AppDatabase
import com.autoledger.suiji.data.db.CaptureLogEntity
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CategoryRuleEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.SubscriptionEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.domain.LedgerStorage
import com.autoledger.suiji.domain.OrganizerStorage
import kotlinx.coroutines.flow.Flow

class RoomLedgerStorage(private val db: AppDatabase) : LedgerStorage, OrganizerStorage {

    val categoriesFlow: Flow<List<CategoryEntity>> = db.categoryDao().observeActive()
    val creditCardsFlow: Flow<List<CreditCardEntity>> = db.creditCardDao().observeActive()
    val transactionsFlow: Flow<List<TransactionEntity>> = db.transactionDao().observeAll()
    val subscriptionsFlow: Flow<List<SubscriptionEntity>> = db.subscriptionDao().observeActive()
    val rulesFlow: Flow<List<CategoryRuleEntity>> = db.categoryRuleDao().observeAll()
    val captureLogsFlow: Flow<List<CaptureLogEntity>> = db.captureLogDao().observeRecent(200)

    override suspend fun getActiveCategories(): List<CategoryEntity> = db.categoryDao().getActive()

    override suspend fun getAllCategories(): List<CategoryEntity> = db.categoryDao().getAll()

    override suspend fun getActiveCreditCards(): List<CreditCardEntity> = db.creditCardDao().getActive()

    override suspend fun getCategoryRules(): List<CategoryRuleEntity> = db.categoryRuleDao().getAll()

    override suspend fun getAllTransactions(): List<TransactionEntity> = db.transactionDao().getAll()

    override suspend fun incrementRuleHit(rule: CategoryRuleEntity) {
        db.categoryRuleDao().update(
            rule.copy(hitCount = rule.hitCount + 1, updatedAtMillis = System.currentTimeMillis())
        )
    }

    override suspend fun upsertRule(pattern: String, categoryId: Long, creditCardId: Long?) {
        val clean = pattern.trim()
        if (clean.length < 2) return
        val existing = db.categoryRuleDao().findByPattern(clean)
        if (existing != null) {
            db.categoryRuleDao().update(
                existing.copy(
                    categoryId = categoryId,
                    creditCardId = creditCardId ?: existing.creditCardId,
                    hitCount = existing.hitCount + 1,
                    updatedAtMillis = System.currentTimeMillis()
                )
            )
        } else {
            db.categoryRuleDao().insert(
                CategoryRuleEntity(
                    pattern = clean,
                    matchField = "ANY",
                    categoryId = categoryId,
                    creditCardId = creditCardId,
                    hitCount = 1,
                    updatedAtMillis = System.currentTimeMillis()
                )
            )
        }
    }

    override suspend fun remapRules(oldCategoryId: Long, newCategoryId: Long) {
        val rules = db.categoryRuleDao().getAll()
        for (rule in rules) {
            if (rule.categoryId == oldCategoryId) {
                db.categoryRuleDao().update(rule.copy(categoryId = newCategoryId, updatedAtMillis = System.currentTimeMillis()))
            }
        }
    }

    override suspend fun findRecentSameAmount(
        amountCents: Long,
        type: String,
        minTime: Long,
        maxTime: Long
    ): List<TransactionEntity> = db.transactionDao().findRecentSameAmount(amountCents, type, minTime, maxTime)

    override suspend fun findRefundCandidates(
        sinceMillis: Long,
        minRemainingCents: Long
    ): List<TransactionEntity> = db.transactionDao().findRefundCandidates(sinceMillis, minRemainingCents)

    override suspend fun getTransactionById(id: Long): TransactionEntity? = db.transactionDao().getById(id)

    override suspend fun insertTransaction(entity: TransactionEntity): Long = db.transactionDao().insert(entity)

    override suspend fun updateTransaction(entity: TransactionEntity) = db.transactionDao().update(entity)

    suspend fun deleteTransactionById(id: Long) = db.transactionDao().deleteById(id)

    override suspend fun insertCaptureLog(log: CaptureLogEntity) {
        db.captureLogDao().insert(log)
        db.captureLogDao().trimOld()
    }

    suspend fun clearCaptureLogs() = db.captureLogDao().clearAll()

    override suspend fun insertCategory(category: CategoryEntity): Long = db.categoryDao().insert(category)
    override suspend fun updateCategory(category: CategoryEntity) = db.categoryDao().update(category)
    override suspend fun archiveCategory(id: Long) = db.categoryDao().archive(id)

    override suspend fun insertCreditCard(card: CreditCardEntity): Long = db.creditCardDao().insert(card)
    suspend fun updateCreditCard(card: CreditCardEntity) = db.creditCardDao().update(card)
    suspend fun archiveCreditCard(id: Long) = db.creditCardDao().archive(id)

    suspend fun insertSubscription(sub: SubscriptionEntity): Long = db.subscriptionDao().insert(sub)
    suspend fun updateSubscription(sub: SubscriptionEntity) = db.subscriptionDao().update(sub)
    suspend fun deleteSubscription(id: Long) = db.subscriptionDao().deleteById(id)

    suspend fun deleteRule(id: Long) = db.categoryRuleDao().deleteById(id)

    suspend fun getRecentCaptureLogs(limit: Int = 200): List<CaptureLogEntity> = db.captureLogDao().getRecent(limit)

    suspend fun getAllForBackup(): BackupPayload = BackupPayload(
        categories = db.categoryDao().getAll(),
        creditCards = db.creditCardDao().getAll(),
        transactions = db.transactionDao().getAll(),
        rules = db.categoryRuleDao().getAll(),
        subscriptions = db.subscriptionDao().getAll()
    )

    suspend fun restoreFromBackup(payload: BackupPayload) {
        db.withTransaction {
            db.transactionDao().clearAll()
            db.categoryRuleDao().clearAll()
            db.subscriptionDao().clearAll()
            db.creditCardDao().clearAll()
            db.categoryDao().clearAll()

            if (payload.categories.isNotEmpty()) db.categoryDao().insertAll(payload.categories)
            if (payload.creditCards.isNotEmpty()) db.creditCardDao().insertAll(payload.creditCards)
            if (payload.subscriptions.isNotEmpty()) db.subscriptionDao().insertAll(payload.subscriptions)
            if (payload.rules.isNotEmpty()) db.categoryRuleDao().insertAll(payload.rules)
            if (payload.transactions.isNotEmpty()) db.transactionDao().insertAll(payload.transactions)
        }
    }
}

@kotlinx.serialization.Serializable
data class BackupPayload(
    val exportedAtMillis: Long = System.currentTimeMillis(),
    val appVersion: String = com.autoledger.suiji.BuildConfig.VERSION_NAME,
    val categories: List<CategoryEntity> = emptyList(),
    val creditCards: List<CreditCardEntity> = emptyList(),
    val transactions: List<TransactionEntity> = emptyList(),
    val rules: List<CategoryRuleEntity> = emptyList(),
    val subscriptions: List<SubscriptionEntity> = emptyList()
)
