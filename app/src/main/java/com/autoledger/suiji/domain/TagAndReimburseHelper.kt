package com.autoledger.suiji.domain

import com.autoledger.suiji.data.db.SubscriptionEntity
import com.autoledger.suiji.data.model.SubscriptionCycle
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

object TagAndReimburseHelper {

    private val channelTagRules: List<Pair<List<String>, String>> = listOf(
        listOf("山姆", "sam's", "samsclub") to "#山姆",
        listOf("盒马", "freshippo") to "#盒马",
        listOf("永辉") to "#永辉",
        listOf("1号会员店", "一号会员店") to "#1号会员店",
        listOf("叮咚买菜") to "#叮咚买菜"
    )

    fun detectChannelTags(vararg texts: String): List<String> {
        val hay = texts.joinToString(" ").lowercase()
        if (hay.isBlank()) return emptyList()
        return channelTagRules
            .filter { (keywords, _) -> keywords.any { hay.contains(it.lowercase()) } }
            .map { it.second }
            .distinct()
    }

    fun mergeTags(existing: String, extra: List<String>): String {
        val current = existing.split(",", " ", "，")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { if (it.startsWith("#")) it else "#$it" }
        val added = extra
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { if (it.startsWith("#")) it else "#$it" }
        return (current + added).distinct().joinToString(",")
    }

    fun calcReimburseAmountCents(baseCents: Long, percent: Int): Long {
        if (baseCents <= 0L || percent <= 0) return 0L
        val clamped = percent.coerceIn(0, 100)
        return (baseCents * clamped + 50L) / 100L
    }

    fun nextChargeDate(sub: SubscriptionEntity, today: LocalDate = LocalDate.now()): Pair<LocalDate, Long> {
        val day = sub.billingDay.coerceIn(1, 28)
        val nextDate = if (sub.billingCycle == SubscriptionCycle.YEARLY.name) {
            val month = sub.billingMonth.coerceIn(1, 12)
            val thisYearYm = YearMonth.of(today.year, month)
            val candidate = thisYearYm.atDay(minOf(day, thisYearYm.lengthOfMonth()))
            if (!candidate.isBefore(today)) {
                candidate
            } else {
                val nextYearYm = YearMonth.of(today.year + 1, month)
                nextYearYm.atDay(minOf(day, nextYearYm.lengthOfMonth()))
            }
        } else {
            val thisYm = YearMonth.from(today)
            val candidate = thisYm.atDay(minOf(day, thisYm.lengthOfMonth()))
            if (!candidate.isBefore(today)) {
                candidate
            } else {
                val nextYm = thisYm.plusMonths(1)
                nextYm.atDay(minOf(day, nextYm.lengthOfMonth()))
            }
        }
        val daysUntil = ChronoUnit.DAYS.between(today, nextDate)
        return nextDate to daysUntil
    }
}
