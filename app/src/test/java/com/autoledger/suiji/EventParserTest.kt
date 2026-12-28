package com.autoledger.suiji

import com.autoledger.suiji.capture.EventParser
import com.autoledger.suiji.data.model.CaptureChannel
import com.autoledger.suiji.data.model.RawCaptureEvent
import com.autoledger.suiji.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventParserTest {

    @Test
    fun parseWeChatBankOfficialAccountExpense() {
        val event = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = EventParser.PKG_WECHAT,
            appName = "微信",
            title = "招商银行信用卡",
            content = "您尾号1234的招商银行信用卡于今日19:14消费人民币107.60元，交易商户：山姆会员商店。"
        )
        val parsed = EventParser.parse(event)
        assertNotNull(parsed)
        assertEquals(TransactionType.EXPENSE, parsed!!.type)
        assertEquals(10760L, parsed.amountCents)
        assertEquals("招商银行", parsed.bankHint)
        assertEquals("1234", parsed.cardLast4)
        assertTrue(parsed.isBankNoticeSource)
        assertTrue(parsed.merchant.contains("山姆"))
    }

    @Test
    fun parseWeChatAccessibilityPaySuccessPage() {
        val event = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_WECHAT,
            appName = "微信",
            title = "支付成功",
            content = "支付成功\n¥38.50\n收款方：猪脚饭外卖店\n付款方式：工商银行信用卡(5678)\n完成"
        )
        val parsed = EventParser.parse(event)
        assertNotNull(parsed)
        assertEquals(TransactionType.EXPENSE, parsed!!.type)
        assertEquals(3850L, parsed.amountCents)
        assertEquals("工商银行", parsed.bankHint)
        assertEquals("5678", parsed.cardLast4)
        assertEquals("猪脚饭外卖店", parsed.merchant)
    }

    @Test
    fun parseWeChatRefundNotification() {
        val event = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = EventParser.PKG_WECHAT,
            appName = "微信",
            title = "微信支付",
            content = "微信支付退款通知\n退款金额：¥116.00\n退款商户：京东商城\n退回招商银行信用卡(1234)"
        )
        val parsed = EventParser.parse(event)
        assertNotNull(parsed)
        assertEquals(TransactionType.REFUND, parsed!!.type)
        assertEquals(11600L, parsed.amountCents)
        assertEquals("1234", parsed.cardLast4)
    }

    @Test
    fun parseAlipayRepaymentExcludedAsRepayment() {
        val event = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = EventParser.PKG_ALIPAY,
            appName = "支付宝",
            title = "支付宝通知",
            content = "信用卡还款成功，已向招商银行信用卡(1234)还款5000.00元"
        )
        val parsed = EventParser.parse(event)
        assertNotNull(parsed)
        assertEquals(TransactionType.REPAYMENT, parsed!!.type)
        assertEquals(500000L, parsed.amountCents)
        assertEquals("1234", parsed.cardLast4)
    }

    @Test
    fun ignoreVerificationCodeAndPendingPaymentPages() {
        val otpEvent = RawCaptureEvent(
            channel = CaptureChannel.NOTIFICATION,
            packageName = "com.android.mms",
            appName = "短信",
            title = "95555",
            content = "【招商银行】您的验证码为884210，您正在消费107.60元，请勿泄露。"
        )
        assertNull(EventParser.parse(otpEvent))

        val unpaidEvent = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_JD,
            appName = "京东",
            title = "收银台",
            content = "待支付\n扫地机器人配件\n¥116.00\n立即支付"
        )
        assertNull(EventParser.parse(unpaidEvent))
    }

    @Test
    fun ignoreTaobaoOrderHistorySearchAndProductDetailPages() {
        // 真实用户截图复现：淘宝搜索历史订单 kindle（含交易成功、实付款、历史日期、再买一单、多条价格）
        val taobaoHistory = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_TAOBAO,
            appName = "淘宝",
            title = "跳往搜索页",
            content = """
                全部
                kindle
                跳往搜索页
                亚马逊 new kindle558保护套
                ¥26
                2017.06.09
                实付款 ¥26
                申请开票
                闲鱼转卖
                再买一单
                Kindle 同步推
                交易成功
                ¥15.8
                2017.05.22
                实付款 ¥15.8
                删除订单
                第八代亚马逊 Kindle 电子书阅读器
                交易成功
                ¥528
                2016.11.10
                实付款 ¥528
            """.trimIndent(),
            timestampMillis = 1_798_163_979_000L // 2026-12-25
        )
        assertNull(EventParser.parse(taobaoHistory))

        // 即使没有“再买一单”等词，单纯历史日期 + 交易成功 也必须拦截
        val oldDetail = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_TAOBAO,
            appName = "淘宝",
            title = "订单信息",
            content = "支付成功\n商品：保护套\n2026.12.01\n实付款 ¥26.00",
            timestampMillis = 1_798_163_979_000L
        )
        assertNull(EventParser.parse(oldDetail))

        // 商品详情页（含加入购物车/立即购买）绝不触发
        val productPage = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_JD,
            appName = "京东",
            title = "商品详情",
            content = "商品详情\n扫地机器人配件\n¥116.00\n加入购物车\n立即购买"
        )
        assertNull(EventParser.parse(productPage))

        // 淘宝/支付宝收银台预付款弹窗（含「使用密码」与「支付成功得绿色能量5g」促销文案）绝不提前抓取默认卡
        val taobaoPrePayCashier = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_TAOBAO,
            appName = "淘宝",
            title = "关闭",
            content = "关闭\n使用密码\n支付金额13.90元\n支付成功得绿色能量5g\n招商银行信用卡(1234)"
        )
        assertNull(EventParser.parse(taobaoPrePayCashier))

        // 支付宝首页信息流（松开刷新 / 搜索框 / 天气）绝不误捕获或误合并
        val alipayHomeFeed = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_ALIPAY,
            appName = "支付宝",
            title = "松开刷新",
            content = "松开刷新\n杭州\n晴 4℃\n搜索框\n你有一笔13.90元的支出"
        )
        assertNull(EventParser.parse(alipayHomeFeed))

        // 京东支付成功页下的促销优惠券/抽奖文案（如「12元宝藏金券」「满3.1减3」）绝不能污染商品摘要
        val jdPaySuccessWithPromo = RawCaptureEvent(
            channel = CaptureChannel.ACCESSIBILITY,
            packageName = EventParser.PKG_JD,
            appName = "京东",
            title = "支付成功",
            content = "支付成功\n京东支付¥12.5，共优惠¥0.1\n查看订单\n12元宝藏金券\n下单抽抽乐\n满5.01减5元"
        )
        val parsedJd = EventParser.parse(jdPaySuccessWithPromo)
        assertNotNull(parsedJd)
        assertEquals(1250L, parsedJd!!.amountCents)
        assertEquals("", parsedJd.itemSummary)
    }
}
