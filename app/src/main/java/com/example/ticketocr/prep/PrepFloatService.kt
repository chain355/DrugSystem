package com.example.ticketocr.prep

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.ticketocr.settings.AppSettings
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 备货悬浮球：悬浮在药师帮上方，可拖动并记忆位置。
 * 展开后显示未执行备货清单，逐项勾选即写回“已执行”；
 * 点“已完成执行备货”把剩余项目发送到微信并关闭悬浮球。
 */
class PrepFloatService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var root: FrameLayout
    private lateinit var panel: LinearLayout
    private lateinit var bubble: LinearLayout
    private lateinit var bubbleTitle: TextView
    private lateinit var bubblePrice: TextView
    private lateinit var bubbleCheck: CheckBox
    private var bindingBubbleCheck = false
    private lateinit var ball: FrameLayout
    private lateinit var params: WindowManager.LayoutParams
    private var expanded = false
    private var items: List<PrepRepository.Item> = emptyList()
    private var prices: Map<String, PrepRepository.Price> = emptyMap()
    /** 展开面板里的滚动容器，拖动排序重建列表后用来还原滚动位置。 */
    private var listScroll: ScrollView? = null
    private val appFontScale by lazy { AppSettings.fontScale(this) }

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        build()
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (::wm.isInitialized) reload()
        // 被系统回收后自动重建悬浮球，而不是让用户以为它“消失了”。
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // 解锁 / 折叠屏展开等会重建 WindowManager 参数，重新夹取位置并确保视图仍在窗口上。
        runCatching {
            clamp()
            wm.updateViewLayout(root, params)
        }
        ensureAttached()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { if (::root.isInitialized) wm.removeView(root) }
        super.onDestroy()
    }

    /**
     * 锁屏休眠时部分 ROM 会把 overlay 窗口摘掉（进程还在、视图已不在窗口上），
     * 解锁后表现为悬浮球凭空消失。监听亮屏 / 解锁，检测到视图已脱离窗口就重新挂上。
     */
    private fun registerScreenReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(screenReceiver, filter)
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> savePosition()
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> ensureAttached()
            }
        }
    }

    private fun savePosition() {
        if (!::params.isInitialized) return
        runCatching {
            getSharedPreferences("prep_float", MODE_PRIVATE).edit()
                .putInt("x", params.x).putInt("y", params.y).apply()
        }
    }

    /** 视图脱离窗口（被 ROM 摘除 / 进程重建）时重新 addView，避免解锁后悬浮球消失。 */
    private fun ensureAttached() {
        if (!::root.isInitialized || !::wm.isInitialized) return
        if (root.isAttachedToWindow) {
            if (root.visibility != View.VISIBLE) root.visibility = View.VISIBLE
            return
        }
        runCatching { wm.addView(root, params) }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun reload() {
        // 折叠气泡一次只显示第一条，顺序必须和展开面板一致：
        // 中药饮片整体在前、西药整体在后，组内常用药优先。
        items = PrepRepository.load(this)
            .filter { it.list == PrepRepository.PLANNED }
            .sortedWith(
                compareByDescending<PrepRepository.Item> { it.herb }
                    // 用户长按拖动过的顺序优先；没拖过的按常用优先兜底。
                    .thenBy { it.order ?: Int.MAX_VALUE }
                    .thenByDescending { PrepRepository.isCommon(it.name) }
                    .thenBy { it.name },
            )
        prices = PrepRepository.prices(this)
        if (items.isEmpty()) {
            toast("没有待执行的备货项目")
            stopSelf()
            return
        }
        render()
    }

    private fun build() {
        val metrics = resources.displayMetrics
        root = FrameLayout(this)
        params = WindowManager.LayoutParams(
            dp(300),
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val prefs = getSharedPreferences("prep_float", MODE_PRIVATE)
            x = prefs.getInt("x", (metrics.widthPixels - dp(300)).coerceAtLeast(0))
            y = prefs.getInt("y", (metrics.heightPixels * 0.58f).roundToInt())
            x = x.coerceIn(0, (metrics.widthPixels - dp(300)).coerceAtLeast(0))
            y = y.coerceIn(0, (metrics.heightPixels - dp(120)).coerceAtLeast(0))
        }

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = round(Color.parseColor("#C2141418"), 22)
            setPadding(dp(13), dp(12), dp(13), dp(12))
            elevation = dp(16).toFloat()
        }
        root.addView(
            panel,
            FrameLayout.LayoutParams(dp(292), FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(58)
                gravity = Gravity.END
            },
        )

        bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(Color.parseColor("#C016161B"), 16)
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        bubbleTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 10.5f * appFontScale
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        bubbleCheck = CheckBox(this).apply {
            isChecked = false
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#A9B8F2"))
            contentDescription = "标记已执行"
            minWidth = 0
            minHeight = 0
            setPadding(0, 0, 0, 0)
            setOnCheckedChangeListener { _, checked ->
                if (!checked || bindingBubbleCheck) return@setOnCheckedChangeListener
                val first = items.firstOrNull() ?: return@setOnCheckedChangeListener
                markDone(first)
            }
        }
        val bubbleTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bubbleTop.addView(bubbleTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bubbleTop.addView(
            bubbleCheck,
            LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(2) },
        )
        bubblePrice = TextView(this).apply {
            setTextColor(Color.parseColor("#9FAFEF"))
            textSize = 8.5f * appFontScale
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(1), 0, 0)
        }
        bubble.addView(bubbleTop)
        bubble.addView(bubblePrice)

        // 悬浮球：中草药图标 + 主题色圆形描边（底色与左侧折叠条一致，浅色界面也看得清）。
        ball = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#C016161B"))
                setStroke((1.5f * resources.displayMetrics.density).roundToInt(), Color.parseColor("#7F97D8"))
            }
            elevation = dp(6).toFloat()
            addView(
                ImageView(context).apply {
                    setImageResource(com.example.ticketocr.R.drawable.ic_herb)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                FrameLayout.LayoutParams(dp(46), dp(46)).apply { gravity = Gravity.CENTER },
            )
        }

        // 折叠条与悬浮球放进同一个水平容器并垂直居中对齐，
        // 不再用各自 topMargin 凑中线（字号 / 行数一变就会偏）。
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            bubble,
            LinearLayout.LayoutParams(dp(188), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(4)
            },
        )
        header.addView(ball, LinearLayout.LayoutParams(dp(54), dp(54)))
        root.addView(
            header,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = dp(2)
            },
        )

        bindDrag(ball)
        bindDrag(bubble)

        runCatching { wm.addView(root, params) }
            .onFailure { toast("悬浮球无法显示：${it.message}") }
    }

    private fun bindDrag(target: View) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) moved = true
                    if (moved) {
                        params.x = (startX + dx).roundToInt()
                        params.y = (startY + dy).roundToInt()
                        clamp()
                        runCatching { wm.updateViewLayout(root, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        getSharedPreferences("prep_float", MODE_PRIVATE).edit()
                            .putInt("x", params.x).putInt("y", params.y).apply()
                    } else {
                        toggle()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun clamp() {
        val m = resources.displayMetrics
        params.x = params.x.coerceIn(0, (m.widthPixels - dp(300)).coerceAtLeast(0))
        val used = if (expanded) {
            ((panel.layoutParams as? FrameLayout.LayoutParams)?.height ?: dp(300)) + dp(58)
        } else {
            dp(70)
        }
        params.y = params.y.coerceIn(0, (m.heightPixels - used).coerceAtLeast(0))
    }

    private fun toggle() {
        panel.animate().cancel()
        expanded = !expanded
        if (expanded) {
            bubble.visibility = View.GONE
            renderPanel()
            panel.alpha = 0f
            panel.translationY = -dp(10).toFloat()
            panel.visibility = View.VISIBLE
            panel.animate().alpha(1f).translationY(0f).setDuration(180).start()
            clamp()
        } else {
            panel.animate().alpha(0f).translationY(-dp(10).toFloat()).setDuration(150).withEndAction {
                panel.visibility = View.GONE
                panel.alpha = 1f
                panel.translationY = 0f
            }.start()
            bubble.visibility = View.VISIBLE
        }
        runCatching { wm.updateViewLayout(root, params) }
    }

    /** 勾选即写回“已执行”，并从悬浮清单移除；全部勾完后自动关闭悬浮球。 */
    private fun markDone(item: PrepRepository.Item) {
        PrepRepository.update(this, item.name, PrepRepository.DONE, null)
        items = items.filterNot { it.name == item.name }
        if (items.isEmpty()) {
            toast("备货已全部执行")
            stopSelf()
            return
        }
        panel.post { render() }
    }

    private fun render() {
        updateBubble()
        bubble.visibility = if (items.isNotEmpty() && !expanded) View.VISIBLE else bubble.visibility
        if (expanded) renderPanel()
    }

    /** 折叠条只显示清单第一条（顺序即面板顺序，拖动排序后同步刷新）。 */
    private fun updateBubble() {
        bindingBubbleCheck = true
        bubbleCheck.isChecked = false
        bindingBubbleCheck = false
        val first = items.firstOrNull()
        bubbleTitle.text = first?.let {
            drugEmoji(it.herb) + " " + it.name + "  " +
                (it.qty?.let { q -> fmt(q) + " " + it.unit } ?: "数量待定")
        } ?: "待备货"
        val price = first?.let { PrepRepository.priceOf(prices, it) }
        val priceLine = priceText(price, first?.unit.orEmpty())
        bubblePrice.text = priceLine
        bubblePrice.visibility = if (priceLine.isBlank()) View.GONE else View.VISIBLE
    }

    /** 与备货列表一致：饮片用草、成药用药丸作药名前缀。 */
    private fun drugEmoji(herb: Boolean): String = if (herb) "🍀" else "💊"

    private fun priceText(price: PrepRepository.Price?, unit: String): String {
        val parts = buildList {
            price?.market?.let { add("市场 ¥" + "%.2f".format(it) + "/" + unit) }
            price?.li?.let { add("李燚峰 ¥" + "%.2f".format(it) + "/" + unit) }
        }
        return parts.joinToString("  ·  ")
    }

    private fun renderPanel() {
        panel.removeAllViews()
        panel.addView(TextView(this).apply {
            text = "待备货 ${items.size} 项"
            setTextColor(Color.WHITE)
            textSize = 13f * appFontScale
            typeface = Typeface.DEFAULT_BOLD
        })
        panel.addView(TextView(this).apply {
            text = "点击方框标记已执行 · 长按条目拖动排序"
            setTextColor(Color.parseColor("#8E8E99"))
            textSize = 9.5f * appFontScale
            setPadding(0, dp(2), 0, dp(7))
        })
        // 清单可能上百项：滚动区固定占满剩余高度，底部“已完成”按钮始终可点。
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            addView(
                list,
                android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        listScroll = scroll
        panel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        // 悬浮清单按前缀分组：中药饮片在前，西药在后；药名本身带 emoji 前缀。
        // 每个分组独立容器，拖动排序只在组内进行，不会打乱分组标题。
        val groups = listOf(
            "中药饮片" to items.filter { it.herb },
            "西药" to items.filter { !it.herb },
        )
        groups.forEach { (groupName, groupItems) ->
            if (groupItems.isEmpty()) return@forEach
            list.addView(TextView(this).apply {
                text = "$groupName · ${groupItems.size} 项"
                setTextColor(Color.parseColor("#9FAFEF"))
                textSize = 10f * appFontScale
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(5), 0, dp(3))
            })
            val groupBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                tag = groupName
            }
            list.addView(
                groupBox,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            groupItems.forEach { item ->
                groupBox.addView(
                    buildItemRow(item, groupBox, scroll),
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
        }
        val maxPanel = (resources.displayMetrics.heightPixels * 0.66f).roundToInt()
        val groupCount = groups.count { it.second.isNotEmpty() }
        val want = dp(142) + items.size * dp(58) + groupCount * dp(28)
        (panel.layoutParams as? FrameLayout.LayoutParams)?.height = want.coerceAtMost(maxPanel).coerceAtLeast(dp(180))
        panel.addView(TextView(this).apply {
            text = "已完成执行备货"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#101321"))
            textSize = 12.5f * appFontScale
            typeface = Typeface.DEFAULT_BOLD
            background = round(Color.parseColor("#A9B8F2"), 20)
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener { finishAndShare() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })
    }

    private fun buildItemRow(
        item: PrepRepository.Item,
        group: LinearLayout,
        scroll: ScrollView,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(7), 0, dp(7))
            tag = item.name
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = drugEmoji(item.herb) + " " + item.name
            setTextColor(Color.WHITE)
            textSize = 11.5f * appFontScale
        })
        top.addView(TextView(this).apply {
            text = "  " + (item.qty?.let { q -> fmt(q) + " " + item.unit } ?: "数量待定")
            setTextColor(Color.parseColor("#B7C3EA"))
            textSize = 9.5f * appFontScale
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val check = CheckBox(this).apply {
            isChecked = false
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#A9B8F2"))
            setOnCheckedChangeListener { _, checked ->
                if (checked) markDone(item)
            }
        }
        top.addView(check, LinearLayout.LayoutParams(dp(26), dp(26)))
        row.addView(top)
        val price = PrepRepository.priceOf(prices, item)
        val priceLine = priceText(price, item.unit)
        if (priceLine.isNotBlank()) {
            row.addView(TextView(this).apply {
                text = priceLine
                setTextColor(Color.parseColor("#9FAFEF"))
                textSize = 9.5f * appFontScale
                setPadding(0, dp(3), 0, 0)
            })
        }
        // 分隔线做进行内，分组容器里只剩行视图，拖动换位时下标才干净。
        row.addView(
            View(this).apply { setBackgroundColor(Color.parseColor("#2B2B33")) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1),
        )
        bindRowDrag(row, group, scroll)
        return row
    }

    // 拖动排序：拖动期间只做视觉位移，松手才改数据并重建列表。
    // 之前边拖边 removeView/addView 会在布局尚未完成的帧里读到旧坐标，
    // 补偿值算成 0，导致被拖条目压在别的条目上、原槽位留白、顺序也存不下来。
    private var dragRow: View? = null
    private var dragGroup: LinearLayout? = null
    private var dragScroll: ScrollView? = null
    private var dragDownRawY = 0f
    private var dragScrolled = 0
    private var dragStartIndex = -1
    private var dragTargetIndex = -1

    private fun bindRowDrag(row: View, group: LinearLayout, scroll: ScrollView) {
        row.setOnTouchListener { v, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) dragDownRawY = event.rawY
            if (dragRow !== v) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    moveDrag(v, event.rawY, group, scroll)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    endDrag()
                    true
                }
                else -> true
            }
        }
        row.setOnLongClickListener { v ->
            if (dragRow != null) {
                true
            } else {
                dragRow = v
                dragGroup = group
                dragScroll = scroll
                dragScrolled = 0
                dragStartIndex = group.indexOfChild(v)
                dragTargetIndex = dragStartIndex
                v.animate().cancel()
                v.alpha = 0.95f
                v.elevation = dp(10).toFloat()
                // 阻断 ScrollView 抢手势，否则一移动就被判成滚动。
                group.requestDisallowInterceptTouchEvent(true)
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                true
            }
        }
    }

    private fun moveDrag(row: View, rawY: Float, group: LinearLayout, scroll: ScrollView) {
        val scrolled = edgeAutoScroll(scroll, rawY)
        dragScrolled += scrolled
        // 内容滚动会带着条目一起动，这里把滚动量补回来，条目才稳稳跟手。
        row.translationY = rawY - dragDownRawY + dragScrolled

        // 只按原始布局计算插入位（拖动期间不改布局，坐标始终有效）。
        val center = row.top + row.height / 2f + row.translationY
        var target = 0
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child === row) continue
            if (child.top + child.height / 2f < center) target++
        }
        target = target.coerceIn(0, group.childCount - 1)
        if (target == dragTargetIndex) return
        dragTargetIndex = target

        // 让开位置：被打乱到的条目朝反方向平移一个行高，视觉上腾出落点。
        val shift = row.height
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child === row) continue
            val dy = when {
                target > dragStartIndex && i in (dragStartIndex + 1)..target -> -shift
                target < dragStartIndex && i in target..(dragStartIndex - 1) -> shift
                else -> 0
            }
            if (child.translationY != dy.toFloat()) {
                child.animate().translationY(dy.toFloat()).setDuration(110).start()
            }
        }
    }

    /** 拖到滚动区上下边缘时自动滚屏，返回本帧滚动的像素。 */
    private fun edgeAutoScroll(scroll: ScrollView, rawY: Float): Int {
        val loc = IntArray(2)
        scroll.getLocationOnScreen(loc)
        val top = loc[1]
        val bottom = top + scroll.height
        val edge = dp(46)
        val step = dp(8)
        val content = scroll.getChildAt(0) ?: return 0
        val maxScroll = (content.height - scroll.height).coerceAtLeast(0)
        val old = scroll.scrollY
        when {
            rawY < top + edge && old > 0 -> scroll.scrollTo(0, (old - step).coerceAtLeast(0))
            rawY > bottom - edge && old < maxScroll -> scroll.scrollTo(0, (old + step).coerceAtMost(maxScroll))
        }
        return scroll.scrollY - old
    }

    private fun endDrag() {
        val row = dragRow
        val group = dragGroup
        val scroll = dragScroll
        dragRow = null
        dragGroup = null
        dragScroll = null
        if (row == null || group == null) return

        val from = dragStartIndex
        val to = dragTargetIndex
        row.translationY = 0f
        row.alpha = 1f
        row.elevation = 0f
        for (i in 0 until group.childCount) group.getChildAt(i).animate().cancel()
        group.requestDisallowInterceptTouchEvent(false)

        val names = (0 until group.childCount)
            .mapNotNull { group.getChildAt(it).tag as? String }
            .toMutableList()
        if (from in names.indices && to in names.indices && from != to) {
            names.add(to, names.removeAt(from))
        }
        if (names.isEmpty()) return

        PrepRepository.saveOrder(this, names)
        // 同步内存顺序，否则下次勾选重建面板会退回旧顺序。
        val ordered = names.mapNotNull { name -> items.firstOrNull { it.name == name } }
        val rest = items.filter { it.name !in names }
        items = if (ordered.firstOrNull()?.herb == true) ordered + rest else rest + ordered
        updateBubble()

        // 松手后按新顺序重建一次列表，彻底避开布局未刷新带来的错位；滚动位置保持不动。
        val keepScroll = scroll?.scrollY ?: 0
        renderPanel()
        listScroll?.post { listScroll?.scrollTo(0, keepScroll) }
    }

    private fun finishAndShare() {
        val remain = items
        if (remain.isNotEmpty()) {
            val text = buildString {
                append("备货清单\n")
                remain.forEach { append(it.name).append("  ").append(it.qty?.let { q -> fmt(q) + " " + it.unit } ?: "数量待定").append('\n') }
            }
            // 先交给透明代理 Activity 等分享页返回；只有用户确认已发送后才写 done。
            val proxy = Intent(this, PrepShareActivity::class.java).apply {
                putExtra(PrepShareActivity.EXTRA_TEXT, text)
                putStringArrayListExtra(
                    PrepShareActivity.EXTRA_NAMES,
                    ArrayList(remain.map { it.name }),
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { startActivity(proxy) }
                .onFailure {
                    toast("无法打开微信分享：${it.message}")
                    // 分享没起来时恢复悬浮球，避免用户以为清单已经处理完。
                    runCatching { startService(Intent(this, PrepFloatService::class.java)) }
                }
            // 不在这里清空/停止：等代理页确认“已发送”或“取消”后再刷新，
            // 取消时悬浮球会自动恢复原来的待执行清单。
        }
    }

    private fun fmt(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.')

    private fun round(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
