package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.model.ConnectionStatus
import com.example.model.OverlayPositionMode
import com.example.model.OverlayTranslationItem
import com.example.model.ServiceStatus
import com.example.model.TranslatorSettings
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Ultra-lightweight native WindowManager overlay controller.
 * Uses pure Android Views + View pooling + diff-guarded updates to keep RAM < 3 MB
 * and avoid stealing render frames from the running game.
 */
class FloatingOverlayController(
    private val context: Context,
    private val onTogglePause: () -> Unit,
    private val onToggleVisibility: () -> Unit,
    private val onStopRequested: () -> Unit,
    private val onSettingsUpdated: (fontSizeSp: Float?, opacity: Float?, posMode: OverlayPositionMode?, lockPos: Boolean?) -> Unit,
    private val onManualTranslateRequested: (String) -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val arabicTypeface: Typeface? by lazy {
        runCatching { ResourcesCompat.getFont(context, R.font.noto_sans_arabic) }.getOrNull()
    }

    private var subtitleContainer: FrameLayout? = null
    private var subtitleLayoutParams: WindowManager.LayoutParams? = null
    private var anchoredStack: LinearLayout? = null
    private val pooledTextViews = ArrayList<TextView>(8)

    private var controlRoot: LinearLayout? = null
    private var controlLayoutParams: WindowManager.LayoutParams? = null
    private var statusDot: View? = null
    private var statusLabel: TextView? = null
    private var expandedPanel: LinearLayout? = null
    private var quickSettingsPanel: LinearLayout? = null
    private var manualInputPanel: LinearLayout? = null
    private var manualEditText: EditText? = null
    private var btnPause: ImageButton? = null
    private var btnVisibility: ImageButton? = null
    private var posModeButton: Button? = null
    private var lockButton: Button? = null

    private var currentSettings = TranslatorSettings()
    private var isVisible = true
    private var isPaused = false
    private var isExpanded = false
    private var isQuickSettingsOpen = false
    private var isManualInputOpen = false
    private var lastItems: List<OverlayTranslationItem> = emptyList()
    private var lastSignature: String = ""

    private val overlayWindowType: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    fun attach(initialSettings: TranslatorSettings) {
        currentSettings = initialSettings
        attachSubtitleLayer()
        attachControlBubble()
    }

    fun applySettings(settings: TranslatorSettings) {
        val changed = currentSettings != settings
        currentSettings = settings
        if (!changed) return

        posModeButton?.text = "Layout: ${settings.overlayPositionMode.displayName}"
        lockButton?.text = if (settings.lockOverlayPosition) "Pos: Locked" else "Pos: Movable"
        renderTranslations(lastItems, forceRedraw = true)
    }

    fun updateStatus(
        serviceStatus: ServiceStatus,
        connectionStatus: ConnectionStatus,
        overlayVisible: Boolean,
        paused: Boolean
    ) {
        isVisible = overlayVisible
        isPaused = paused

        subtitleContainer?.visibility = if (overlayVisible && !paused) View.VISIBLE else View.GONE

        btnVisibility?.setImageResource(
            if (overlayVisible) android.R.drawable.ic_menu_view else android.R.drawable.ic_menu_close_clear_cancel
        )
        btnPause?.setImageResource(
            if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause
        )

        val dotColor = when {
            serviceStatus == ServiceStatus.PROTECTED_FALLBACK -> Color.parseColor("#F59E0B")
            paused -> Color.parseColor("#94A3B8")
            connectionStatus == ConnectionStatus.ERROR -> Color.parseColor("#EF4444")
            connectionStatus == ConnectionStatus.TRANSLATING -> Color.parseColor("#38BDF8")
            else -> Color.parseColor("#00E5A3")
        }
        (statusDot?.background as? GradientDrawable)?.setColor(dotColor)

        statusLabel?.text = when {
            serviceStatus == ServiceStatus.PROTECTED_FALLBACK -> "Fallback"
            paused -> "Paused"
            connectionStatus == ConnectionStatus.TRANSLATING -> "Translating"
            connectionStatus == ConnectionStatus.OFFLINE -> "Cached"
            else -> "AR Live"
        }
    }

    fun renderTranslations(items: List<OverlayTranslationItem>, forceRedraw: Boolean = false) {
        lastItems = items
        val container = subtitleContainer ?: return

        if (!isVisible || isPaused || items.isEmpty()) {
            if (lastSignature.isNotEmpty() || forceRedraw) {
                hideAllPooledViews()
                anchoredStack?.removeAllViews()
                lastSignature = ""
            }
            return
        }

        val signature = buildString {
            append(currentSettings.overlayPositionMode.ordinal)
            append('|')
            append(currentSettings.fontSizeSp)
            append('|')
            append(currentSettings.backgroundOpacity)
            append('|')
            append(currentSettings.showOriginalHint)
            items.forEach {
                append('|')
                append(it.arabicText)
                append('@')
                append((it.normX * 20).roundToInt())
                append(',')
                append((it.normY * 20).roundToInt())
            }
        }
        if (!forceRedraw && signature == lastSignature) return
        lastSignature = signature

        val metrics = context.resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels
        val padH = dp(10)
        val padV = dp(6)
        val alphaInt = (currentSettings.backgroundOpacity * 255).roundToInt().coerceIn(60, 242)
        val bgColor = Color.argb(alphaInt, 11, 16, 27)

        if (currentSettings.overlayPositionMode == OverlayPositionMode.FOLLOW_ORIGINAL) {
            anchoredStack?.visibility = View.GONE
            val visibleCount = items.size.coerceAtMost(8)
            ensurePoolSize(visibleCount)

            for (i in 0 until visibleCount) {
                val item = items[i]
                val tv = pooledTextViews[i]
                tv.visibility = View.VISIBLE
                tv.text = formatDisplayText(item)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, currentSettings.fontSizeSp)
                tv.background = createPillBackground(bgColor, dp(10).toFloat(), Color.argb(110, 0, 229, 163))
                tv.setPadding(padH, padV, padH, padV)

                val maxW = (screenW * 0.86f).roundToInt()
                tv.maxWidth = maxW

                val lp = (tv.layoutParams as? FrameLayout.LayoutParams)
                    ?: FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT
                    )

                // Position centered horizontally around original box, right near original Y
                val targetX = ((item.normX + item.normWidth * 0.5f) * screenW - (screenW * 0.3f))
                    .roundToInt()
                    .coerceIn(dp(8), (screenW - dp(160)).coerceAtLeast(dp(8)))
                val targetY = (item.normY * screenH)
                    .roundToInt()
                    .coerceIn(dp(24), (screenH - dp(96)).coerceAtLeast(dp(24)))

                lp.gravity = Gravity.TOP or Gravity.START
                lp.leftMargin = targetX
                lp.topMargin = targetY
                tv.layoutParams = lp
            }
            for (i in visibleCount until pooledTextViews.size) {
                pooledTextViews[i].visibility = View.GONE
            }
        } else {
            // Anchored Subtitle Mode (Bottom or Top)
            hideAllPooledViews()
            val stack = anchoredStack ?: return
            stack.visibility = View.VISIBLE
            stack.removeAllViews()

            val stackLp = (stack.layoutParams as? FrameLayout.LayoutParams)
                ?: FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            stackLp.gravity = if (currentSettings.overlayPositionMode == OverlayPositionMode.TOP_SUBTITLE) {
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            } else {
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            }
            stackLp.setMargins(dp(16), dp(36), dp(16), dp(36))
            stack.layoutParams = stackLp

            items.take(4).forEach { item ->
                val tv = createStyledArabicTextView().apply {
                    text = formatDisplayText(item)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, currentSettings.fontSizeSp)
                    background = createPillBackground(bgColor, dp(12).toFloat(), Color.argb(120, 0, 229, 163))
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = dp(6)
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                }
                stack.addView(tv)
            }
        }
        container.requestLayout()
    }

    private fun formatDisplayText(item: OverlayTranslationItem): String {
        return if (currentSettings.showOriginalHint) {
            "${item.arabicText}\n(${item.sourceText})"
        } else {
            item.arabicText
        }
    }

    private fun attachSubtitleLayer() {
        val root = FrameLayout(context).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        val stack = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        root.addView(
            stack,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        runCatching {
            windowManager.addView(root, params)
            subtitleContainer = root
            subtitleLayoutParams = params
            anchoredStack = stack
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachControlBubble() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = createPillBackground(
                Color.argb(232, 13, 21, 32),
                dp(16).toFloat(),
                Color.argb(170, 0, 229, 163)
            )
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40)
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#00E5A3"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                marginEnd = dp(6)
                marginStart = dp(4)
            }
        }
        statusDot = dot

        val label = TextView(context).apply {
            text = "AR Live"
            setTextColor(Color.parseColor("#F1F5F9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(6), 0)
        }
        statusLabel = label

        topRow.addView(dot)
        topRow.addView(label)

        // Expanded Action Row
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        val visBtn = createActionIconButton(android.R.drawable.ic_menu_view, "Show or hide") {
            onToggleVisibility()
        }
        btnVisibility = visBtn

        val pauseBtn = createActionIconButton(android.R.drawable.ic_media_pause, "Pause or resume") {
            onTogglePause()
        }
        btnPause = pauseBtn

        val manualBtn = createActionIconButton(android.R.drawable.ic_menu_edit, "Quick translate") {
            isManualInputOpen = !isManualInputOpen
            isQuickSettingsOpen = false
            updateSubPanels()
        }

        val settingsBtn = createActionIconButton(android.R.drawable.ic_menu_preferences, "Quick settings") {
            isQuickSettingsOpen = !isQuickSettingsOpen
            isManualInputOpen = false
            updateSubPanels()
        }

        val stopBtn = createActionIconButton(android.R.drawable.ic_menu_close_clear_cancel, "Stop translator") {
            onStopRequested()
        }

        actionRow.addView(visBtn)
        actionRow.addView(pauseBtn)
        actionRow.addView(manualBtn)
        actionRow.addView(settingsBtn)
        actionRow.addView(stopBtn)
        expandedPanel = actionRow
        topRow.addView(actionRow)

        val settingsPanel = buildQuickSettingsPanel()
        quickSettingsPanel = settingsPanel

        val manualPanel = buildManualInputPanel()
        manualInputPanel = manualPanel

        root.addView(topRow)
        root.addView(settingsPanel)
        root.addView(manualPanel)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(96)
        }

        var startX = 0
        var startY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false

        topRow.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).roundToInt()
                    val dy = (event.rawY - touchStartY).roundToInt()
                    if (!currentSettings.lockOverlayPosition && (abs(dx) > 6 || abs(dy) > 6)) {
                        moved = true
                        params.x = startX + dx
                        params.y = startY + dy
                        runCatching { windowManager.updateViewLayout(root, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        isExpanded = !isExpanded
                        if (!isExpanded) {
                            isQuickSettingsOpen = false
                            isManualInputOpen = false
                        }
                        updateSubPanels()
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager.addView(root, params)
            controlRoot = root
            controlLayoutParams = params
        }
    }

    private fun buildQuickSettingsPanel(): LinearLayout {
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(6), dp(8), dp(6), dp(4))
        }

        val fontLabel = TextView(context).apply {
            text = "Font Size: ${currentSettings.fontSizeSp.roundToInt()}sp"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        val fontSeek = SeekBar(context).apply {
            max = 16
            progress = (currentSettings.fontSizeSp - 12f).roundToInt().coerceIn(0, 16)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val sp = 12f + p
                    fontLabel.text = "Font Size: ${sp.roundToInt()}sp"
                    if (fromUser) onSettingsUpdated(sp, null, null, null)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val opLabel = TextView(context).apply {
            text = "Opacity: ${(currentSettings.backgroundOpacity * 100).roundToInt()}%"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        val opSeek = SeekBar(context).apply {
            max = 70
            progress = ((currentSettings.backgroundOpacity - 0.25f) * 100).roundToInt().coerceIn(0, 70)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val op = (25 + p) / 100f
                    opLabel.text = "Opacity: ${25 + p}%"
                    if (fromUser) onSettingsUpdated(null, op, null, null)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val rowButtons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }

        val posBtn = Button(context).apply {
            text = "Layout: ${currentSettings.overlayPositionMode.displayName}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.WHITE)
            background = createPillBackground(Color.parseColor("#1E293B"), dp(8).toFloat(), Color.parseColor("#334155"))
            setOnClickListener {
                val values = OverlayPositionMode.entries
                val next = values[(currentSettings.overlayPositionMode.ordinal + 1) % values.size]
                text = "Layout: ${next.displayName}"
                onSettingsUpdated(null, null, next, null)
            }
        }
        posModeButton = posBtn

        val lckBtn = Button(context).apply {
            text = if (currentSettings.lockOverlayPosition) "Pos: Locked" else "Pos: Movable"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.WHITE)
            background = createPillBackground(Color.parseColor("#1E293B"), dp(8).toFloat(), Color.parseColor("#334155"))
            setOnClickListener {
                val nextLock = !currentSettings.lockOverlayPosition
                text = if (nextLock) "Pos: Locked" else "Pos: Movable"
                onSettingsUpdated(null, null, null, nextLock)
            }
        }
        lockButton = lckBtn

        rowButtons.addView(posBtn, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(4) })
        rowButtons.addView(lckBtn, LinearLayout.LayoutParams(0, dp(36), 1f))

        panel.addView(fontLabel)
        panel.addView(fontSeek)
        panel.addView(opLabel)
        panel.addView(opSeek)
        panel.addView(rowButtons)
        return panel
    }

    private fun buildManualInputPanel(): LinearLayout {
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(4), dp(8), dp(4), dp(4))
        }
        val input = EditText(context).apply {
            hint = "Type English text..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = createPillBackground(Color.parseColor("#1E293B"), dp(8).toFloat(), Color.parseColor("#334155"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            maxLines = 2
        }
        manualEditText = input

        val goBtn = Button(context).apply {
            text = "AR"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = createPillBackground(Color.parseColor("#00E5A3"), dp(8).toFloat(), Color.TRANSPARENT)
            setOnClickListener {
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    onManualTranslateRequested(text)
                    input.setText("")
                    isManualInputOpen = false
                    updateSubPanels()
                }
            }
        }

        panel.addView(input, LinearLayout.LayoutParams(dp(170), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(6)
        })
        panel.addView(goBtn, LinearLayout.LayoutParams(dp(48), dp(36)))
        return panel
    }

    private fun updateSubPanels() {
        expandedPanel?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        quickSettingsPanel?.visibility = if (isExpanded && isQuickSettingsOpen) View.VISIBLE else View.GONE
        manualInputPanel?.visibility = if (isExpanded && isManualInputOpen) View.VISIBLE else View.GONE

        // Toggle WindowManager focusability only when manual input is open so game keyboard focus isn't stolen otherwise
        val root = controlRoot ?: return
        val params = controlLayoutParams ?: return
        if (isExpanded && isManualInputOpen) {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            runCatching { windowManager.updateViewLayout(root, params) }
            manualEditText?.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(manualEditText, InputMethodManager.SHOW_IMPLICIT)
        } else {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            runCatching { windowManager.updateViewLayout(root, params) }
        }
    }

    private fun createActionIconButton(
        resId: Int,
        desc: String,
        onClick: () -> Unit
    ): ImageButton {
        return ImageButton(context).apply {
            setImageResource(resId)
            contentDescription = desc
            setColorFilter(Color.parseColor("#E2E8F0"))
            background = createPillBackground(Color.parseColor("#1E293B"), dp(10).toFloat(), Color.TRANSPARENT)
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                marginStart = dp(4)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun ensurePoolSize(required: Int) {
        val container = subtitleContainer ?: return
        while (pooledTextViews.size < required) {
            val tv = createStyledArabicTextView().apply {
                visibility = View.GONE
            }
            pooledTextViews.add(tv)
            container.addView(tv)
        }
    }

    private fun hideAllPooledViews() {
        for (tv in pooledTextViews) {
            tv.visibility = View.GONE
        }
    }

    private fun createStyledArabicTextView(): TextView {
        return TextView(context).apply {
            setTextColor(Color.parseColor("#F8FAFC"))
            arabicTypeface?.let { typeface = it }
            textDirection = View.TEXT_DIRECTION_RTL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            ellipsize = TextUtils.TruncateAt.END
            maxLines = 4
            setShadowLayer(2f, 0f, 1f, Color.BLACK)
        }
    }

    private fun createPillBackground(fillColor: Int, radiusPx: Float, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            if (strokeColor != Color.TRANSPARENT) {
                setStroke(dp(1), strokeColor)
            }
        }
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    fun destroy() {
        subtitleContainer?.let { runCatching { windowManager.removeViewImmediate(it) } }
        controlRoot?.let { runCatching { windowManager.removeViewImmediate(it) } }
        subtitleContainer = null
        controlRoot = null
        pooledTextViews.clear()
        anchoredStack = null
    }
}
