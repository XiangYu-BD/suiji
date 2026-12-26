package com.autoledger.suiji.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories WHERE isArchived = 0 ORDER BY parentId ASC, sortOrder ASC, id ASC")
    fun observeActive(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE isArchived = 0 ORDER BY parentId ASC, sortOrder ASC, id ASC")
    suspend fun getActive(): List<CategoryEntity>

    @Query("SELECT * FROM categories ORDER BY parentId ASC, sortOrder ASC, id ASC")
    suspend fun getAll(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): CategoryEntity?

    @Query("SELECT * FROM categories WHERE name = :name AND isArchived = 0 LIMIT 1")
    suspend fun findByName(name: String): CategoryEntity?

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<CategoryEntity>)

    @Update
    suspend fun update(entity: CategoryEntity)

    @Query("UPDATE categories SET isArchived = 1 WHERE id = :id")
    suspend fun archive(id: Long)

    @Query("DELETE FROM categories")
    suspend fun clearAll()
}

@Dao
interface CreditCardDao {
    @Query("SELECT * FROM credit_cards WHERE isArchived = 0 ORDER BY isDefault DESC, id ASC")
    fun observeActive(): Flow<List<CreditCardEntity>>

    @Query("SELECT * FROM credit_cards WHERE isArchived = 0 ORDER BY isDefault DESC, id ASC")
    suspend fun getActive(): List<CreditCardEntity>

    @Query("SELECT * FROM credit_cards ORDER BY id ASC")
    suspend fun getAll(): List<CreditCardEntity>

    @Query("SELECT * FROM credit_cards WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): CreditCardEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CreditCardEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<CreditCardEntity>)

    @Update
    suspend fun update(entity: CreditCardEntity)

    @Query("UPDATE credit_cards SET isArchived = 1 WHERE id = :id")
    suspend fun archive(id: Long)

    @Query("DELETE FROM credit_cards")
    suspend fun clearAll()
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY timestampMillis DESC, id DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY timestampMillis DESC, id DESC")
    suspend fun getAll(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE amountCents = :amountCents
          AND type = :type
          AND timestampMillis BETWEEN :minTime AND :maxTime
        ORDER BY timestampMillis DESC
        """
    )
    suspend fun findRecentSameAmount(
        amountCents: Long,
        type: String,
        minTime: Long,
        maxTime: Long
    ): List<TransactionEntity>

    @Query(
        """
        SELECT * FROM transactions
        WHERE type = 'EXPENSE'
          AND status IN ('NORMAL', 'PARTIALLY_REFUNDED')
          AND timestampMillis >= :sinceMillis
          AND (amountCents - refundedCents) >= :minRemainingCents
        ORDER BY timestampMillis DESC
        """
    )
    suspend fun findRefundCandidates(
        sinceMillis: Long,
        minRemainingCents: Long
    ): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE linkedTransactionId = :originalId ORDER BY timestampMillis DESC")
    suspend fun findLinkedRefunds(originalId: Long): List<TransactionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<TransactionEntity>)

    @Update
    suspend fun update(entity: TransactionEntity)

    @Delete
    suspend fun delete(entity: TransactionEntity)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM transactions")
    suspend fun clearAll()
}

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions WHERE isActive = 1 ORDER BY billingCycle ASC, billingDay ASC, id ASC")
    fun observeActive(): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions ORDER BY id ASC")
    suspend fun getAll(): List<SubscriptionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SubscriptionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<SubscriptionEntity>)

    @Update
    suspend fun update(entity: SubscriptionEntity)

    @Query("DELETE FROM subscriptions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM subscriptions")
    suspend fun clearAll()
}

@Dao
interface CategoryRuleDao {
    @Query("SELECT * FROM category_rules ORDER BY hitCount DESC, updatedAtMillis DESC")
    fun observeAll(): Flow<List<CategoryRuleEntity>>

    @Query("SELECT * FROM category_rules ORDER BY hitCount DESC, LENGTH(pattern) DESC")
    suspend fun getAll(): List<CategoryRuleEntity>

    @Query("SELECT * FROM category_rules WHERE pattern = :pattern LIMIT 1")
    suspend fun findByPattern(pattern: String): CategoryRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CategoryRuleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<CategoryRuleEntity>)

    @Update
    suspend fun update(entity: CategoryRuleEntity)

    @Query("DELETE FROM category_rules WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM category_rules")
    suspend fun clearAll()
}

@Dao
interface CaptureLogDao {
    @Query("SELECT * FROM capture_logs ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 200): Flow<List<CaptureLogEntity>>

    @Query("SELECT * FROM capture_logs ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 200): List<CaptureLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CaptureLogEntity): Long

    @Query("DELETE FROM capture_logs WHERE id NOT IN (SELECT id FROM capture_logs ORDER BY timestampMillis DESC LIMIT 500)")
    suspend fun trimOld()

    @Query("DELETE FROM capture_logs")
    suspend fun clearAll()
}
