package com.example.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.capture.NormalizedRect
import com.example.model.ConnectionStatus
import com.example.model.OverlayPositionMode
import com.example.model.OverlayTranslationItem
import com.example.model.ServiceStatus
import com.example.model.TranslatorSettings
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Esports-HUD floating WindowManager overlay controller with:
 * - Crisp programmatic vector iconography (no dated system drawables)
 * - Smooth edge-snap dragging and idle auto-dimming
 * - Draggable & resizable OCR Focus Box (cuts CPU/RAM on busy games)
 * - Instant Scan trigger, Quick-Translate input, Live Font/Opacity/Layout controls
 * - Self-exclusion coordinates + view pooling for zero-allocation subtitle updates
 */
class FloatingOverlayController(
    private val context: Context,
    private val onTogglePause: () -> Unit,
    private val onToggleVisibility: () -> Unit,
    private val onStopRequested: () -> Unit,
    private val onSettingsUpdated: (fontSizeSp: Float?, opacity: Float?, posMode: OverlayPositionMode?, lockPos: Boolean?) -> Unit,
    private val onManualTranslateRequested: (String) -> Unit,
    private val onFocusRegionChanged: (NormalizedRect?) -> Unit = {},
    private val onForceScanRequested: () -> Unit = {}
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val arabicTypeface: Typeface? by lazy {
        runCatching { ResourcesCompat.getFont(context, R.font.noto_sans_arabic) }.getOrNull()
    }

    private var subtitleContainer: FrameLayout? = null
    private var anchoredStack: LinearLayout? = null
    private val pooledTextViews = ArrayList<TextView>(8)

    private var controlRoot: LinearLayout? = null
    private var controlLayoutParams: WindowManager.LayoutParams? = null
    private var statusDot: View? = null
    private var statusLabel: TextView? = null
    private var errorBanner: TextView? = null
    private var expandedPanel: LinearLayout? = null
    private var quickSettingsPanel: LinearLayout? = null
    private var manualInputPanel: LinearLayout? = null
    private var manualEditText: EditText? = null
    private var btnPause: ImageButton? = null
    private var btnVisibility: ImageButton? = null
    private var btnFocusBox: ImageButton? = null
    private var posModeButton: Button? = null
    private var lockButton: Button? = null

    private var focusBoxRoot: FrameLayout? = null
    private var focusBoxParams: WindowManager.LayoutParams? = null
    private var isFocusBoxEnabled = false

    private var currentSettings = TranslatorSettings()
    private var isVisible = true
    private var isPaused = false
    private var isExpanded = false
    private var isQuickSettingsOpen = false
    private var isManualInputOpen = false
    private var lastItems: List<OverlayTranslationItem> = emptyList()
    private var lastSignature: String = ""

    private enum class HudIcon {
        EYE_ON, EYE_OFF, PAUSE, PLAY, FOCUS, SCAN, KEYBOARD, SLIDERS, CLOSE
    }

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

    fun getControlPillNormRect(): NormalizedRect? {
        val root = controlRoot ?: return null
        val params = controlLayoutParams ?: return null
        val dm = context.resources.displayMetrics
        val sw = dm.widthPixels.coerceAtLeast(1).toFloat()
        val sh = dm.heightPixels.coerceAtLeast(1).toFloat()
        val w = root.width.takeIf { it > 0 } ?: dp(104)
        val h = root.height.takeIf { it > 0 } ?: dp(40)
        return NormalizedRect(
            left = (params.x / sw).coerceIn(0f, 1f),
            top = (params.y / sh).coerceIn(0f, 1f),
            right = ((params.x + w) / sw).coerceIn(0f, 1f),
            bottom = ((params.y + h) / sh).coerceIn(0f, 1f)
        )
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
        paused: Boolean,
        targetLangCode: String = currentSettings.targetLanguageCode,
        errorMessage: String? = null
    ) {
        isVisible = overlayVisible
        isPaused = paused

        subtitleContainer?.visibility = if (overlayVisible && !paused) View.VISIBLE else View.GONE

        btnVisibility?.setImageBitmap(
            renderHudIcon(
                if (overlayVisible) HudIcon.EYE_ON else HudIcon.EYE_OFF,
                if (overlayVisible) Color.parseColor("#E2E8F0") else Color.parseColor("#94A3B8")
            )
        )
        btnPause?.setImageBitmap(
            renderHudIcon(
                if (paused) HudIcon.PLAY else HudIcon.PAUSE,
                if (paused) Color.parseColor("#00E5A3") else Color.parseColor("#E2E8F0")
            )
        )

        val dotColor = when {
            serviceStatus == ServiceStatus.PROTECTED_FALLBACK -> Color.parseColor("#F59E0B")
            paused -> Color.parseColor("#94A3B8")
            connectionStatus == ConnectionStatus.ERROR || connectionStatus == ConnectionStatus.OFFLINE_NO_MODEL ->
                Color.parseColor("#EF4444")
            connectionStatus == ConnectionStatus.TRANSLATING -> Color.parseColor("#38BDF8")
            connectionStatus == ConnectionStatus.OFFLINE_LOCAL -> Color.parseColor("#00E5A3")
            else -> Color.parseColor("#00E5A3")
        }
        (statusDot?.background as? GradientDrawable)?.setColor(dotColor)

        val tgtTag = targetLangCode.uppercase(Locale.US)
        statusLabel?.text = when {
            serviceStatus == ServiceStatus.PROTECTED_FALLBACK -> "Fallback"
            paused -> "Paused"
            connectionStatus == ConnectionStatus.TRANSLATING -> "$tgtTag..."
            connectionStatus == ConnectionStatus.OFFLINE_LOCAL -> "$tgtTag Off"
            connectionStatus == ConnectionStatus.ERROR || connectionStatus == ConnectionStatus.OFFLINE_NO_MODEL ->
                "$tgtTag Err"
            else -> "$tgtTag Live"
        }

        // Keep pill sleek and translucent when collapsed and idle
        controlRoot?.alpha = if (isExpanded || connectionStatus == ConnectionStatus.TRANSLATING) 1.0f else 0.84f

        if (!errorMessage.isNullOrBlank()) {
            errorBanner?.text = errorMessage
            errorBanner?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        } else {
            errorBanner?.text = ""
            errorBanner?.visibility = View.GONE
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
                append(it.translatedText)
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
        val padH = dp(12)
        val padV = dp(7)
        val alphaInt = (currentSettings.backgroundOpacity * 255).roundToInt().coerceIn(68, 244)
        val bgColor = Color.argb(alphaInt, 9, 14, 24)
        val borderColor = Color.argb(145, 0, 229, 163)

        if (currentSettings.overlayPositionMode == OverlayPositionMode.FOLLOW_ORIGINAL) {
            anchoredStack?.visibility = View.GONE
            val visibleCount = items.size.coerceAtMost(8)
            ensurePoolSize(visibleCount)

            for (i in 0 until visibleCount) {
                val item = items[i]
                val tv = pooledTextViews[i]
                applyDirectionAndTypeface(tv, item.isRtl)
                tv.visibility = View.VISIBLE
                tv.text = formatDisplayText(item)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, currentSettings.fontSizeSp)
                tv.background = createPillBackground(bgColor, dp(12).toFloat(), borderColor)
                tv.setPadding(padH, padV, padH, padV)
                tv.maxWidth = (screenW * 0.88f).roundToInt()

                val lp = (tv.layoutParams as? FrameLayout.LayoutParams)
                    ?: FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT
                    )

                val targetX = (item.normX * screenW)
                    .roundToInt()
                    .coerceIn(dp(8), (screenW - dp(148)).coerceAtLeast(dp(8)))
                val targetY = (item.normY * screenH)
                    .roundToInt()
                    .coerceIn(dp(24), (screenH - dp(84)).coerceAtLeast(dp(24)))

                lp.gravity = Gravity.TOP or Gravity.START
                lp.leftMargin = targetX
                lp.topMargin = targetY
                tv.layoutParams = lp
            }
            for (i in visibleCount until pooledTextViews.size) {
                pooledTextViews[i].visibility = View.GONE
            }
        } else {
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
                val tv = createStyledTextView(item.isRtl).apply {
                    text = formatDisplayText(item)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, currentSettings.fontSizeSp)
                    background = createPillBackground(bgColor, dp(14).toFloat(), borderColor)
                    setPadding(dp(16), dp(9), dp(16), dp(9))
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

    private fun formatDisplayText(item: OverlayTranslationItem): CharSequence {
        if (!currentSettings.showOriginalHint) return item.translatedText
        return SpannableStringBuilder().apply {
            append(item.translatedText)
            append("\n")
            val start = length
            append(item.sourceText)
            setSpan(ForegroundColorSpan(Color.parseColor("#94A3B8")), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(RelativeSizeSpan(0.76f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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
            anchoredStack = stack
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachControlBubble() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            alpha = 0.88f
            background = createPillBackground(
                Color.argb(236, 11, 18, 30),
                dp(18).toFloat(),
                Color.argb(180, 0, 229, 163)
            )
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(36)
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#00E5A3"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                marginEnd = dp(6)
                marginStart = dp(4)
            }
        }
        statusDot = dot

        val label = TextView(context).apply {
            text = "${currentSettings.targetLanguageCode.uppercase(Locale.US)} Live"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(6), 0)
        }
        statusLabel = label

        topRow.addView(dot)
        topRow.addView(label)

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        val visBtn = createActionIconButton(HudIcon.EYE_ON, "Show or hide overlay") {
            onToggleVisibility()
        }
        btnVisibility = visBtn

        val pauseBtn = createActionIconButton(HudIcon.PAUSE, "Pause or resume") {
            onTogglePause()
        }
        btnPause = pauseBtn

        val focusBtn = createActionIconButton(HudIcon.FOCUS, "Toggle dialogue focus box") {
            toggleFocusBox()
        }
        btnFocusBox = focusBtn

        val scanBtn = createActionIconButton(HudIcon.SCAN, "Scan screen now") {
            onForceScanRequested()
            if (lastItems.isNotEmpty()) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val latestText = lastItems.joinToString("\n") { it.translatedText }
                cm?.setPrimaryClip(ClipData.newPlainText("Game Translation", latestText))
            }
        }

        val manualBtn = createActionIconButton(HudIcon.KEYBOARD, "Quick translate") {
            isManualInputOpen = !isManualInputOpen
            isQuickSettingsOpen = false
            updateSubPanels()
        }

        val settingsBtn = createActionIconButton(HudIcon.SLIDERS, "Quick settings") {
            isQuickSettingsOpen = !isQuickSettingsOpen
            isManualInputOpen = false
            updateSubPanels()
        }

        val stopBtn = createActionIconButton(HudIcon.CLOSE, "Stop translator", tintColor = Color.parseColor("#FCA5A5")) {
            onStopRequested()
        }

        actionRow.addView(visBtn)
        actionRow.addView(pauseBtn)
        actionRow.addView(focusBtn)
        actionRow.addView(scanBtn)
        actionRow.addView(manualBtn)
        actionRow.addView(settingsBtn)
        actionRow.addView(stopBtn)
        expandedPanel = actionRow
        topRow.addView(actionRow)

        val errView = TextView(context).apply {
            setTextColor(Color.parseColor("#FCA5A5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(6), dp(4), dp(6), dp(2))
            maxWidth = dp(260)
            visibility = View.GONE
        }
        errorBanner = errView

        val settingsPanel = buildQuickSettingsPanel()
        quickSettingsPanel = settingsPanel

        val manualPanel = buildManualInputPanel()
        manualInputPanel = manualPanel

        root.addView(topRow)
        root.addView(errView)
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
            x = dp(12)
            y = dp(40)
        }

        var startX = 0
        var startY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false

        topRow.setOnTouchListener { _, event ->
            val dm = context.resources.displayMetrics
            val screenW = dm.widthPixels
            val screenH = dm.heightPixels
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    moved = false
                    root.alpha = 1.0f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).roundToInt()
                    val dy = (event.rawY - touchStartY).roundToInt()
                    if (!currentSettings.lockOverlayPosition && (abs(dx) > 6 || abs(dy) > 6)) {
                        moved = true
                        val maxX = (screenW - root.width.coerceAtLeast(dp(80))).coerceAtLeast(0)
                        val maxY = (screenH - dp(80)).coerceAtLeast(dp(32))
                        params.x = (startX + dx).coerceIn(0, maxX)
                        params.y = (startY + dy).coerceIn(dp(28), maxY)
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
                    } else if (!isExpanded && !currentSettings.lockOverlayPosition) {
                        // Snap neatly to closest horizontal edge
                        val pillW = root.width.coerceAtLeast(dp(88))
                        val center = params.x + pillW / 2
                        val targetEdgeX = if (center < screenW / 2) dp(10) else (screenW - pillW - dp(10)).coerceAtLeast(dp(10))
                        animateHorizontalSnap(root, params, targetEdgeX)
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

    private fun animateHorizontalSnap(root: View, params: WindowManager.LayoutParams, targetX: Int) {
        val fromX = params.x
        ValueAnimator.ofInt(fromX, targetX).apply {
            duration = 160L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                runCatching { windowManager.updateViewLayout(root, params) }
            }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun toggleFocusBox() {
        isFocusBoxEnabled = !isFocusBoxEnabled
        btnFocusBox?.setImageBitmap(
            renderHudIcon(
                HudIcon.FOCUS,
                if (isFocusBoxEnabled) Color.parseColor("#00E5A3") else Color.parseColor("#E2E8F0")
            )
        )
        if (!isFocusBoxEnabled) {
            removeFocusBoxView()
            onFocusRegionChanged(null)
            return
        }

        val dm = context.resources.displayMetrics
        val sw = dm.widthPixels
        val sh = dm.heightPixels
        val initialW = (sw * 0.84f).roundToInt().coerceAtLeast(dp(180))
        val initialH = (sh * 0.24f).roundToInt().coerceAtLeast(dp(110))
        val initialX = ((sw - initialW) / 2).coerceAtLeast(dp(12))
        val initialY = (sh * 0.60f).roundToInt().coerceIn(dp(60), (sh - initialH - dp(40)).coerceAtLeast(dp(60)))

        val box = FrameLayout(context).apply {
            background = createPillBackground(
                Color.argb(32, 0, 229, 163),
                dp(14).toFloat(),
                Color.argb(230, 0, 229, 163)
            )
        }

        val tag = TextView(context).apply {
            text = "OCR Focus · Drag or Resize"
            setTextColor(Color.parseColor("#002116"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            background = createPillBackground(Color.parseColor("#00E5A3"), dp(8).toFloat(), Color.TRANSPARENT)
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        box.addView(
            tag,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(dp(8), dp(6), 0, 0) }
        )

        val resizeHandle = View(context).apply {
            background = createPillBackground(Color.parseColor("#00E5A3"), dp(10).toFloat(), Color.parseColor("#09111E"))
        }
        box.addView(
            resizeHandle,
            FrameLayout.LayoutParams(dp(24), dp(24), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(4), dp(4))
            }
        )

        val params = WindowManager.LayoutParams(
            initialW,
            initialH,
            overlayWindowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        var dragStartX = 0
        var dragStartY = 0
        var touchX = 0f
        var touchY = 0f

        box.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = params.x
                    dragStartY = params.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - touchX).roundToInt()
                    val dy = (ev.rawY - touchY).roundToInt()
                    params.x = (dragStartX + dx).coerceIn(0, (sw - params.width).coerceAtLeast(0))
                    params.y = (dragStartY + dy).coerceIn(dp(24), (sh - params.height).coerceAtLeast(dp(24)))
                    runCatching { windowManager.updateViewLayout(box, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    emitFocusBoxRect(params, sw, sh)
                    true
                }
                else -> false
            }
        }

        var resizeStartW = 0
        var resizeStartH = 0
        var rTouchX = 0f
        var rTouchY = 0f

        resizeHandle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resizeStartW = params.width
                    resizeStartH = params.height
                    rTouchX = ev.rawX
                    rTouchY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - rTouchX).roundToInt()
                    val dy = (ev.rawY - rTouchY).roundToInt()
                    params.width = (resizeStartW + dx).coerceIn(dp(140), (sw - params.x).coerceAtLeast(dp(140)))
                    params.height = (resizeStartH + dy).coerceIn(dp(72), (sh - params.y).coerceAtLeast(dp(72)))
                    runCatching { windowManager.updateViewLayout(box, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    emitFocusBoxRect(params, sw, sh)
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager.addView(box, params)
            focusBoxRoot = box
            focusBoxParams = params
            emitFocusBoxRect(params, sw, sh)
            Toast.makeText(context, "Focus Box active: OCR scans inside box only", Toast.LENGTH_SHORT).show()
        }
    }

    private fun emitFocusBoxRect(params: WindowManager.LayoutParams, sw: Int, sh: Int) {
        val left = (params.x.toFloat() / sw).coerceIn(0f, 0.9f)
        val top = (params.y.toFloat() / sh).coerceIn(0f, 0.9f)
        val right = ((params.x + params.width).toFloat() / sw).coerceIn(left + 0.08f, 1f)
        val bottom = ((params.y + params.height).toFloat() / sh).coerceIn(top + 0.05f, 1f)
        onFocusRegionChanged(NormalizedRect(left, top, right, bottom))
    }

    private fun removeFocusBoxView() {
        focusBoxRoot?.let { runCatching { windowManager.removeViewImmediate(it) } }
        focusBoxRoot = null
        focusBoxParams = null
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
            hint = "Type text to translate..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = createPillBackground(Color.parseColor("#1E293B"), dp(8).toFloat(), Color.parseColor("#334155"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            maxLines = 2
        }
        manualEditText = input

        val goBtn = Button(context).apply {
            text = "GO"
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

        panel.addView(input, LinearLayout.LayoutParams(dp(190), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(6)
        })
        panel.addView(goBtn, LinearLayout.LayoutParams(dp(50), dp(36)))
        return panel
    }

    private fun updateSubPanels() {
        expandedPanel?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        errorBanner?.visibility = if (isExpanded && !errorBanner?.text.isNullOrBlank()) View.VISIBLE else View.GONE
        quickSettingsPanel?.visibility = if (isExpanded && isQuickSettingsOpen) View.VISIBLE else View.GONE
        manualInputPanel?.visibility = if (isExpanded && isManualInputOpen) View.VISIBLE else View.GONE
        controlRoot?.alpha = if (isExpanded) 1.0f else 0.86f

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
        icon: HudIcon,
        desc: String,
        tintColor: Int = Color.parseColor("#E2E8F0"),
        onClick: () -> Unit
    ): ImageButton {
        return ImageButton(context).apply {
            setImageBitmap(renderHudIcon(icon, tintColor))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = desc
            background = createPillBackground(Color.parseColor("#1E293B"), dp(10).toFloat(), Color.parseColor("#334155"))
            minimumWidth = dp(38)
            minimumHeight = dp(38)
            setPadding(dp(7), dp(7), dp(7), dp(7))
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                marginStart = dp(4)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun renderHudIcon(icon: HudIcon, color: Int): Bitmap {
        val size = dp(22).coerceAtLeast(20)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = (size * 0.10f).coerceAtLeast(2f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        val w = size.toFloat()
        val h = size.toFloat()

        when (icon) {
            HudIcon.EYE_ON, HudIcon.EYE_OFF -> {
                val p = Path().apply {
                    moveTo(w * 0.12f, h * 0.50f)
                    quadTo(w * 0.50f, h * 0.16f, w * 0.88f, h * 0.50f)
                    quadTo(w * 0.50f, h * 0.84f, w * 0.12f, h * 0.50f)
                }
                canvas.drawPath(p, stroke)
                canvas.drawCircle(w * 0.50f, h * 0.50f, w * 0.12f, fill)
                if (icon == HudIcon.EYE_OFF) {
                    canvas.drawLine(w * 0.20f, h * 0.80f, w * 0.80f, h * 0.20f, stroke)
                }
            }
            HudIcon.PAUSE -> {
                canvas.drawRoundRect(RectF(w * 0.26f, h * 0.22f, w * 0.42f, h * 0.78f), 3f, 3f, fill)
                canvas.drawRoundRect(RectF(w * 0.58f, h * 0.22f, w * 0.74f, h * 0.78f), 3f, 3f, fill)
            }
            HudIcon.PLAY -> {
                val p = Path().apply {
                    moveTo(w * 0.30f, h * 0.20f)
                    lineTo(w * 0.80f, h * 0.50f)
                    lineTo(w * 0.30f, h * 0.80f)
                    close()
                }
                canvas.drawPath(p, fill)
            }
            HudIcon.FOCUS -> {
                val pad = w * 0.18f
                val arm = w * 0.22f
                canvas.drawLine(pad, pad, pad + arm, pad, stroke)
                canvas.drawLine(pad, pad, pad, pad + arm, stroke)
                canvas.drawLine(w - pad, pad, w - pad - arm, pad, stroke)
                canvas.drawLine(w - pad, pad, w - pad, pad + arm, stroke)
                canvas.drawLine(pad, h - pad, pad + arm, h - pad, stroke)
                canvas.drawLine(pad, h - pad, pad, h - pad - arm, stroke)
                canvas.drawLine(w - pad, h - pad, w - pad - arm, h - pad, stroke)
                canvas.drawLine(w - pad, h - pad, w - pad, h - pad - arm, stroke)
            }
            HudIcon.SCAN -> {
                canvas.drawCircle(w * 0.46f, h * 0.46f, w * 0.24f, stroke)
                canvas.drawLine(w * 0.64f, h * 0.64f, w * 0.84f, h * 0.84f, stroke)
            }
            HudIcon.KEYBOARD -> {
                canvas.drawRoundRect(RectF(w * 0.14f, h * 0.26f, w * 0.86f, h * 0.74f), 4f, 4f, stroke)
                canvas.drawLine(w * 0.30f, h * 0.58f, w * 0.70f, h * 0.58f, stroke)
                canvas.drawCircle(w * 0.32f, h * 0.42f, w * 0.05f, fill)
                canvas.drawCircle(w * 0.50f, h * 0.42f, w * 0.05f, fill)
                canvas.drawCircle(w * 0.68f, h * 0.42f, w * 0.05f, fill)
            }
            HudIcon.SLIDERS -> {
                canvas.drawLine(w * 0.18f, h * 0.34f, w * 0.82f, h * 0.34f, stroke)
                canvas.drawLine(w * 0.18f, h * 0.66f, w * 0.82f, h * 0.66f, stroke)
                canvas.drawCircle(w * 0.38f, h * 0.34f, w * 0.09f, fill)
                canvas.drawCircle(w * 0.64f, h * 0.66f, w * 0.09f, fill)
            }
            HudIcon.CLOSE -> {
                canvas.drawLine(w * 0.26f, h * 0.26f, w * 0.74f, h * 0.74f, stroke)
                canvas.drawLine(w * 0.74f, h * 0.26f, w * 0.26f, h * 0.74f, stroke)
            }
        }
        return bmp
    }

    private fun ensurePoolSize(required: Int) {
        val container = subtitleContainer ?: return
        while (pooledTextViews.size < required) {
            val tv = createStyledTextView(isRtl = true).apply {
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

    private fun createStyledTextView(isRtl: Boolean): TextView {
        return TextView(context).apply {
            setTextColor(Color.parseColor("#F8FAFC"))
            ellipsize = TextUtils.TruncateAt.END
            maxLines = 4
            setShadowLayer(2.5f, 0f, 1.5f, Color.BLACK)
            applyDirectionAndTypeface(this, isRtl)
        }
    }

    private fun applyDirectionAndTypeface(tv: TextView, isRtl: Boolean) {
        if (isRtl) {
            arabicTypeface?.let { tv.typeface = it }
            tv.textDirection = View.TEXT_DIRECTION_RTL
            tv.layoutDirection = View.LAYOUT_DIRECTION_RTL
            tv.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        } else {
            tv.typeface = Typeface.DEFAULT
            tv.textDirection = View.TEXT_DIRECTION_LTR
            tv.layoutDirection = View.LAYOUT_DIRECTION_LTR
            tv.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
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
        removeFocusBoxView()
        subtitleContainer?.let { runCatching { windowManager.removeViewImmediate(it) } }
        controlRoot?.let { runCatching { windowManager.removeViewImmediate(it) } }
        subtitleContainer = null
        controlRoot = null
        pooledTextViews.clear()
        anchoredStack = null
    }
}
