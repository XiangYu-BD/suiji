package com.autoledger.suiji

import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.domain.ReceiptVisionClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ReceiptVisionClientTest {

    @Test
    fun parseMarkdownWrappedJsonReceiptDraft() {
        val client = ReceiptVisionClient()
        val raw = """
            ```json
            {"type":"EXPENSE","amount":"107.60","merchant":"山姆会员商店","item":"鲜牛奶与牛肉卷","category":"山姆","cardLast4":"1234","note":"线下小票"}
            ```
        """.trimIndent()
        val draft = client.parseDraft(raw)
        assertNotNull(draft)
        assertEquals(TransactionType.EXPENSE, draft!!.type)
        assertEquals(10760L, draft.amountCents)
        assertEquals("山姆会员商店", draft.merchant)
        assertEquals("鲜牛奶与牛肉卷", draft.itemSummary)
        assertEquals("山姆", draft.suggestedCategoryName)
        assertEquals("1234", draft.cardLast4)
    }
}
