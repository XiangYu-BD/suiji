package com.autoledger.suiji.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.CreditCardEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.data.model.formatYuan
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 跨全品牌安卓通用的「类灵动岛」顶部轻悬浮确认胶囊：
 * - 自动读取当前设备的 DisplayCutout / 状态栏安全高度作为默认位置，自动贴合各机型挖孔/超级岛下方；
 * - 支持按住胶囊上下拖移微调高度，松手后自动记住用户偏好位置（下次直接出现在同一高度）；
 * - 底部内置内缩圆角倒计时进度条 + 实时跳秒提示，点「改分类 / 换卡」或拖动时自动暂停倒计时；
 * - 支持「取消（真正撤回不入库）」与「超时自动入库 / 需手动确认才入库」双策略。
 */
class QuickBubbleOverlayManager(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentView: View? = null
    private var dismissRunnable: Runnable? = null
    private var tickRunnable: Runnable? = null
    private var progressAnimator: ValueAnimator? = null

    fun canDrawOverlay(): Boolean = Settings.canDrawOverlays(context)

    private fun resolveDefaultTopPx(dp: (Int) -> Int): Int {
        val statusBarRes = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarHeight = if (statusBarRes > 0) context.resources.getDimensionPixelSize(statusBarRes) else dp(32)
        val cutoutTop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                windowManager.currentWindowMetrics.windowInsets.displayCutout?.safeInsetTop ?: 0
            }.getOrDefault(0)
        } else {
            0
        }
        return maxOf(statusBarHeight, cutoutTop) + dp(10)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun showTransactionBubble(
        transaction: TransactionEntity,
        currentCategory: CategoryEntity?,
        categories: List<CategoryEntity>,
        currentCard: CreditCardEntity?,
        cards: List<CreditCardEntity>,
        durationSeconds: Int,
        customOffsetYDp: Int = -1,
        autoConfirmOnTimeout: Boolean = true,
        headerBadge: String? = null,
        onOffsetYChanged: (Int) -> Unit = {},
        onSelectCategory: (CategoryEntity) -> Unit,
        onSelectCard: (CreditCardEntity?) -> Unit,
        onConfirm: () -> Unit = {},
        onCancelDelete: () -> Unit
    ) {
        if (!canDrawOverlay()) return

        mainHandler.post {
            dismissInternal()

            val density = context.resources.displayMetrics.density
            val dp = { value: Int ->
                TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    value.toFloat(),
                    context.resources.displayMetrics
                ).toInt()
            }

            val secTotal = durationSeconds.coerceIn(3, 15)
            val totalMs = secTotal * 1000L
            val isRefund = transaction.type == TransactionType.REFUND.name

            val outerCapsule = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FA10141D"))
                    cornerRadius = dp(24).toFloat()
                    setStroke(dp(1), Color.parseColor("#33FFFFFF"))
                }
                elevation = dp(12).toFloat()
                clipToOutline = true
            }

            // 顶部极简拖移指示条（提示可上下微调位置）
            val dragHandle = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(3)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(6)
                }
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#475569"))
                    cornerRadius = dp(2).toFloat()
                }
            }
            outerCapsule.addView(dragHandle)

            val contentBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(6), dp(16), dp(8))
            }

            // 第一行：分类徽章 + 低置信提醒 + 金额
            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val badgeText = TextView(context).apply {
                text = headerBadge ?: if (isRefund) "退款冲抵" else (currentCategory?.name ?: "随记入账")
                setTextColor(Color.WHITE)
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = GradientDrawable().apply {
                    setColor(
                        if (isRefund) Color.parseColor("#16A34A")
                        else runCatching { Color.parseColor(currentCategory?.colorHex ?: "#1E6BF1") }
                            .getOrDefault(Color.parseColor("#1E6BF1"))
                    )
                    cornerRadius = dp(14).toFloat()
                }
            }
            topRow.addView(badgeText)

            if (transaction.needsReview && !isRefund) {
                val reviewTag = TextView(context).apply {
                    text = "待核对"
                    setTextColor(Color.parseColor("#FDE68A"))
                    textSize = 10.5f
                    setPadding(dp(7), dp(3), dp(7), dp(3))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#42300E"))
                        cornerRadius = dp(10).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(6) }
                }
                topRow.addView(reviewTag)
            }

            val amountText = TextView(context).apply {
                val sign = when (transaction.type) {
                    TransactionType.EXPENSE.name -> "-"
                    TransactionType.REFUND.name, TransactionType.INCOME.name -> "+"
                    else -> ""
                }
                text = "$sign${formatYuan(transaction.amountCents)}"
                setTextColor(if (isRefund) Color.parseColor("#4ADE80") else Color.WHITE)
                textSize = 17.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            topRow.addView(amountText)
            contentBox.addView(topRow)

            // 第二行：商品/商户 + 卡号 + 实时跳秒倒计时提示
            val subtitle = buildString {
                append(transaction.displayTitle)
                val cardLabel = currentCard?.displayLabel ?: transaction.paymentMethodDetail
                if (cardLabel.isNotBlank()) {
                    append(" · ")
                    append(cardLabel)
                }
            }
            val subRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(7))
            }
            val subText = TextView(context).apply {
                text = subtitle
                setTextColor(Color.parseColor("#D1D5DB"))
                textSize = 12.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val modeHint = TextView(context).apply {
                text = if (autoConfirmOnTimeout) "${secTotal}s 自动入库" else "${secTotal}s 内点确认"
                setTextColor(if (autoConfirmOnTimeout) Color.parseColor("#94A3B8") else Color.parseColor("#FBBF24"))
                textSize = 11f
                setPadding(dp(8), 0, 0, 0)
            }
            subRow.addView(subText)
            subRow.addView(modeHint)
            contentBox.addView(subRow)

            // 展开区（点“改分类”或“换卡”展开并暂停倒计时）
            val pickerContainer = HorizontalScrollView(context).apply {
                visibility = View.GONE
                isHorizontalScrollBarEnabled = false
                setPadding(0, 0, 0, dp(8))
            }
            val pickerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            pickerContainer.addView(pickerRow)
            contentBox.addView(pickerContainer)

            // 底部内缩圆角倒计时进度条（不被 24dp 外圆角裁切，视觉清晰直观）
            val progressTrack = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4)).apply {
                    marginStart = dp(18)
                    marginEnd = dp(18)
                    bottomMargin = dp(8)
                }
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1E293B"))
                    cornerRadius = dp(2).toFloat()
                }
                clipToOutline = true
            }
            val progressFill = View(context).apply {
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(4))
                background = GradientDrawable().apply {
                    setColor(
                        if (autoConfirmOnTimeout) Color.parseColor("#3B82F6") else Color.parseColor("#F59E0B")
                    )
                    cornerRadius = dp(2).toFloat()
                }
            }
            progressTrack.addView(progressFill)

            fun pauseAutoTimer(reason: String = "已暂停倒计时") {
                dismissRunnable?.let { mainHandler.removeCallbacks(it) }
                dismissRunnable = null
                tickRunnable?.let { mainHandler.removeCallbacks(it) }
                tickRunnable = null
                progressAnimator?.cancel()
                progressAnimator = null
                modeHint.text = reason
            }

            fun makeChip(label: String, bgHex: String, textHex: String = "#FFFFFF", onClick: () -> Unit): TextView {
                return TextView(context).apply {
                    text = label
                    setTextColor(Color.parseColor(textHex))
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor(bgHex))
                        cornerRadius = dp(14).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginEnd = dp(8)
                    }
                    setOnClickListener { onClick() }
                }
            }

            // 第三行：操作按钮（取消撤回 / 改分类 / 换卡 / 确认）
            val actionRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            actionRow.addView(
                makeChip("取消", "#3B1D24", "#FCA5A5") {
                    pauseAutoTimer()
                    onCancelDelete()
                    dismissInternal()
                }
            )

            if (!isRefund) {
                actionRow.addView(
                    makeChip("改分类", "#263042", "#E2E8F0") {
                        pauseAutoTimer()
                        pickerRow.removeAllViews()
                        val expenseCats = categories.filter { it.type == TransactionType.EXPENSE.name && !it.isArchived }
                        val parentIdsWithChildren = expenseCats.mapNotNull { it.parentId }.toSet()
                        val leafCats = expenseCats.filter { it.parentId != null || it.id !in parentIdsWithChildren }
                        leafCats.forEach { cat ->
                            pickerRow.addView(
                                makeChip(cat.name, if (cat.id == currentCategory?.id) "#1E6BF1" else "#334155") {
                                    onSelectCategory(cat)
                                    dismissInternal()
                                }
                            )
                        }
                        pickerContainer.visibility = View.VISIBLE
                    }
                )
            }

            if (cards.isNotEmpty()) {
                actionRow.addView(
                    makeChip("换卡", "#263042", "#E2E8F0") {
                        pauseAutoTimer()
                        pickerRow.removeAllViews()
                        cards.forEach { card ->
                            pickerRow.addView(
                                makeChip(card.displayLabel, if (card.id == currentCard?.id) "#0EA5E9" else "#334155") {
                                    onSelectCard(card)
                                    dismissInternal()
                                }
                            )
                        }
                        pickerContainer.visibility = View.VISIBLE
                    }
                )
            }

            val spacer = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            }
            actionRow.addView(spacer)

            actionRow.addView(
                makeChip("确认", "#1E6BF1", "#FFFFFF") {
                    pauseAutoTimer()
                    onConfirm()
                    dismissInternal()
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
                }
            )

            contentBox.addView(actionRow)
            outerCapsule.addView(contentBox)
            outerCapsule.addView(progressTrack)

            val screenH = context.resources.displayMetrics.heightPixels
            val initialY = if (customOffsetYDp >= 0) {
                dp(customOffsetYDp).coerceIn(dp(12), screenH / 2)
            } else {
                resolveDefaultTopPx(dp)
            }

            val capsuleWidth = (context.resources.displayMetrics.widthPixels - dp(28)).coerceAtMost(dp(400))
            val params = WindowManager.LayoutParams(
                capsuleWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = initialY
            }

            // 支持按住胶囊空白处/顶部条上下拖动，自动记住位置适配任意机型
            var downRawY = 0f
            var downParamsY = initialY
            var isDraggingPos = false
            outerCapsule.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawY = ev.rawY
                        downParamsY = params.y
                        isDraggingPos = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = (ev.rawY - downRawY).roundToInt()
                        if (!isDraggingPos && abs(dy) > dp(6)) {
                            isDraggingPos = true
                            pauseAutoTimer("松手记住高度")
                        }
                        if (isDraggingPos) {
                            params.y = (downParamsY + dy).coerceIn(dp(12), screenH / 2)
                            runCatching { windowManager.updateViewLayout(outerCapsule, params) }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (isDraggingPos) {
                            val savedDp = (params.y / density).roundToInt().coerceAtLeast(12)
                            onOffsetYChanged(savedDp)
                            modeHint.text = "已记住位置(${savedDp}dp)"
                            isDraggingPos = false
                        }
                        true
                    }
                    else -> false
                }
            }

            runCatching {
                outerCapsule.alpha = 0f
                outerCapsule.translationY = -dp(16).toFloat()
                windowManager.addView(outerCapsule, params)
                currentView = outerCapsule

                outerCapsule.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(200L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()

                // 倒计时进度条动画
                progressFill.pivotX = 0f
                progressAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
                    duration = totalMs
                    interpolator = LinearInterpolator()
                    addUpdateListener { anim ->
                        progressFill.scaleX = anim.animatedValue as Float
                    }
                    start()
                }

                // 实时秒数跳动
                var remainSec = secTotal
                val ticker = object : Runnable {
                    override fun run() {
                        remainSec -= 1
                        if (remainSec > 0) {
                            modeHint.text = if (autoConfirmOnTimeout) "${remainSec}s 自动入库" else "${remainSec}s 内点确认"
                            mainHandler.postDelayed(this, 1000L)
                        }
                    }
                }
                tickRunnable = ticker
                mainHandler.postDelayed(ticker, 1000L)

                val runnable = Runnable {
                    if (autoConfirmOnTimeout) {
                        onConfirm()
                    } else {
                        onCancelDelete()
                    }
                    dismissInternal()
                }
                dismissRunnable = runnable
                mainHandler.postDelayed(runnable, totalMs)
            }
        }
    }

    fun dismiss() {
        mainHandler.post { dismissInternal() }
    }

    private fun dismissInternal() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        tickRunnable?.let { mainHandler.removeCallbacks(it) }
        tickRunnable = null
        progressAnimator?.cancel()
        progressAnimator = null
        currentView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        currentView = null
    }
}
