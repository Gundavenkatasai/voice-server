package com.example.data.telephony

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.data.model.Speaker
import kotlin.math.abs

/**
 * Crash-proof native View builders for EchoAssist's floating WindowManager overlays.
 * Uses native Android Views (never ComposeView) to avoid ViewTreeLifecycleOwner / Recomposer
 * crashes across OEM Android 10–15 skins while matching the warm cream UI v2 palette exactly.
 */
object OverlayViewFactory {
    // Warm Layered Cream v2 palette (exact match to ui/theme/Color.kt)
    private const val CREAM_CANVAS = 0xFFF3ECE0.toInt()
    private const val PURE_CARD = 0xFFFBF6EC.toInt()
    private const val CREAM_SURFACE_VARIANT = 0xFFEBE2D3.toInt()
    private const val WARM_BORDER = 0xFFDFD4C2.toInt()
    private const val FOREST_GREEN = 0xFF1B4332.toInt()
    private const val FOREST_GREEN_MID = 0xFF2D6A4F.toInt()
    private const val SAGE_TINT = 0xFFE8F1EC.toInt()
    private const val SAGE_BORDER = 0xFFCFE0D6.toInt()
    private const val WARM_CORAL = 0xFFE76F51.toInt()
    private const val CORAL_TINT = 0xFFFDEEE9.toInt()
    private const val WARM_AMBER = 0xFFB45309.toInt()
    private const val AMBER_TINT = 0xFFFEF3C7.toInt()
    private const val CHARCOAL_INK = 0xFF1A1F1C.toInt()
    private const val MUTED_SLATE = 0xFF5C6660.toInt()
    private const val WHITE = Color.WHITE

    val QUICK_NUDGES = listOf(
        "Leave at gate",
        "I'll call back",
        "WhatsApp me"
    )

    fun buildIncomingCallCard(
        context: Context,
        state: OverlayState,
        onLetAiAnswer: () -> Unit,
        onClose: () -> Unit
    ): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedShape(context, CREAM_CANVAS, radiusDp = 22f, strokeColor = WARM_BORDER, strokeDp = 1.2f)
            elevation = dpF(context, 10f)
            setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 16))
        }

        // Subtle drag handle pill
        val handle = View(context).apply {
            background = roundedShape(context, WARM_BORDER, radiusDp = 99f)
        }
        val handleLp = LinearLayout.LayoutParams(dp(context, 36), dp(context, 4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(context, 10)
        }
        card.addView(handle, handleLp)

        // Header row: context tag + caller details + close X (48dp touch target)
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val isDelivery = state.contextTag.contains("Delivery", ignoreCase = true)
        val tagBadge = TextView(context).apply {
            text = if (isDelivery) "📦 ${state.contextTag}" else state.contextTag
            setTextColor(if (isDelivery) WARM_AMBER else FOREST_GREEN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = roundedShape(
                context,
                if (isDelivery) AMBER_TINT else SAGE_TINT,
                radiusDp = 99f,
                strokeColor = if (isDelivery) 0xFFFDE68A.toInt() else SAGE_BORDER,
                strokeDp = 1f
            )
            setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4))
        }
        infoCol.addView(
            tagBadge,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val callerTitle = TextView(context).apply {
            text = state.displayTitle
            setTextColor(CHARCOAL_INK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(context, 6), 0, 0)
        }
        infoCol.addView(callerTitle)

        if (!state.callerName.isNullOrBlank() && state.callerNumber.isNotBlank()) {
            val numberSub = TextView(context).apply {
                text = state.callerNumber
                setTextColor(MUTED_SLATE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            infoCol.addView(numberSub)
        }

        headerRow.addView(
            infoCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val closeBtn = FrameLayout(context).apply {
            contentDescription = "Dismiss incoming call overlay"
            minimumWidth = dp(context, 48)
            minimumHeight = dp(context, 48)
            background = rippleRounded(context, Color.TRANSPARENT, WARM_BORDER, radiusDp = 24f)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClose() }
        }
        val closeGlyph = TextView(context).apply {
            text = "×"
            setTextColor(MUTED_SLATE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            gravity = Gravity.CENTER
            background = roundedShape(context, CREAM_SURFACE_VARIANT, radiusDp = 99f)
        }
        closeBtn.addView(
            closeGlyph,
            FrameLayout.LayoutParams(dp(context, 32), dp(context, 32), Gravity.CENTER)
        )
        headerRow.addView(
            closeBtn,
            LinearLayout.LayoutParams(dp(context, 48), dp(context, 48))
        )

        card.addView(headerRow)

        val helperText = TextView(context).apply {
            text = "EchoAssist can screen this call and show you a live transcript."
            setTextColor(MUTED_SLATE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(context, 8), 0, dp(context, 12))
        }
        card.addView(helperText)

        // Primary Forest Green "Let AI Answer" button (min 48dp height)
        val aiAnswerBtn = TextView(context).apply {
            text = "Let AI Answer"
            setTextColor(WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = dp(context, 48)
            contentDescription = "Let AI Answer this call"
            background = rippleRounded(context, FOREST_GREEN, FOREST_GREEN_MID, radiusDp = 14f)
            isClickable = true
            isFocusable = true
            setOnClickListener { onLetAiAnswer() }
        }
        card.addView(
            aiAnswerBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(context, 50)
            )
        )

        return card
    }

    fun buildLiveExpandedCard(
        context: Context,
        state: OverlayState,
        onNudge: (String) -> Unit,
        onTakeOver: () -> Unit,
        onEnd: () -> Unit,
        onMinimize: () -> Unit,
        onToggleAudioRoute: () -> Unit = {},
        onToggleMicMute: () -> Unit = {}
    ): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedShape(context, CREAM_CANVAS, radiusDp = 22f, strokeColor = WARM_BORDER, strokeDp = 1.2f)
            elevation = dpF(context, 12f)
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 14))
        }

        // Top bar: breathing speaking dot + caller + live timer + minimize (48dp target)
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dotContainer = FrameLayout(context)
        val halo = View(context).apply {
            background = roundedShape(context, SAGE_BORDER, radiusDp = 99f)
        }
        val dot = View(context).apply {
            background = roundedShape(context, FOREST_GREEN, radiusDp = 99f)
        }
        dotContainer.addView(halo, FrameLayout.LayoutParams(dp(context, 18), dp(context, 18), Gravity.CENTER))
        dotContainer.addView(dot, FrameLayout.LayoutParams(dp(context, 9), dp(context, 9), Gravity.CENTER))
        startPulseAnimation(halo)

        topBar.addView(
            dotContainer,
            LinearLayout.LayoutParams(dp(context, 22), dp(context, 22)).apply { rightMargin = dp(context, 8) }
        )

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleText = TextView(context).apply {
            text = state.displayTitle
            setTextColor(CHARCOAL_INK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val statusText = TextView(context).apply {
            tag = TAG_TIMER_TEXT
            text = "Live AI Screening · ${state.formattedTimer}"
            setTextColor(FOREST_GREEN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        titleCol.addView(titleText)
        titleCol.addView(statusText)

        topBar.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val routeWrap = FrameLayout(context).apply {
            contentDescription = "Cycle audio output route"
            minimumWidth = dp(context, 48)
            minimumHeight = dp(context, 48)
            isClickable = true
            isFocusable = true
            setOnClickListener { onToggleAudioRoute() }
        }
        val routePill = TextView(context).apply {
            tag = TAG_AUDIO_ROUTE_PILL
            text = state.audioRouteLabel
            setTextColor(FOREST_GREEN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = rippleRounded(context, SAGE_TINT, SAGE_BORDER, radiusDp = 99f, strokeColor = SAGE_BORDER, strokeDp = 1f)
            setPadding(dp(context, 10), dp(context, 5), dp(context, 10), dp(context, 5))
        }
        routeWrap.addView(
            routePill,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        topBar.addView(routeWrap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(context, 48)))

        val minimizeBtn = FrameLayout(context).apply {
            contentDescription = "Minimize live transcript"
            minimumWidth = dp(context, 48)
            minimumHeight = dp(context, 48)
            background = rippleRounded(context, Color.TRANSPARENT, WARM_BORDER, radiusDp = 24f)
            isClickable = true
            isFocusable = true
            setOnClickListener { onMinimize() }
        }
        val minGlyph = TextView(context).apply {
            text = "—"
            setTextColor(MUTED_SLATE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedShape(context, PURE_CARD, radiusDp = 99f, strokeColor = WARM_BORDER, strokeDp = 1f)
        }
        minimizeBtn.addView(minGlyph, FrameLayout.LayoutParams(dp(context, 32), dp(context, 32), Gravity.CENTER))
        topBar.addView(minimizeBtn, LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)))

        card.addView(topBar)

        // Transcript box (last 3–4 turns, auto-scrolling)
        val scroll = ScrollView(context).apply {
            tag = TAG_TRANSCRIPT_SCROLL
            background = roundedShape(context, PURE_CARD, radiusDp = 16f, strokeColor = WARM_BORDER, strokeDp = 1f)
            setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
            isVerticalScrollBarEnabled = false
        }
        val transcriptList = LinearLayout(context).apply {
            tag = TAG_TRANSCRIPT_LIST
            orientation = LinearLayout.VERTICAL
        }
        populateTranscriptTurns(context, transcriptList, state.visibleTurns)
        scroll.addView(transcriptList)

        card.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(context, 136)
            ).apply {
                topMargin = dp(context, 8)
                bottomMargin = dp(context, 10)
            }
        )
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }

        // Quick nudge chips row
        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        val chipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        QUICK_NUDGES.forEachIndexed { idx, label ->
            val chipWrap = FrameLayout(context).apply {
                contentDescription = "Send instruction: $label"
                minimumHeight = dp(context, 48)
                isClickable = true
                isFocusable = true
                setOnClickListener { onNudge(label) }
            }
            val chipVisual = TextView(context).apply {
                text = label
                setTextColor(FOREST_GREEN)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = rippleRounded(context, SAGE_TINT, SAGE_BORDER, radiusDp = 99f, strokeColor = SAGE_BORDER, strokeDp = 1f)
                setPadding(dp(context, 12), dp(context, 7), dp(context, 12), dp(context, 7))
            }
            chipWrap.addView(
                chipVisual,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(context, 48)
            ).apply {
                if (idx < QUICK_NUDGES.lastIndex) rightMargin = dp(context, 8)
            }
            chipRow.addView(chipWrap, lp)
        }
        chipScroll.addView(chipRow)
        card.addView(chipScroll)

        // Action row: Take Over (ForestGreen) + End (WarmCoral)
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val takeOverBtn = TextView(context).apply {
            tag = TAG_TAKEOVER_BTN
            text = when {
                state.isAudioLiveHuman && state.isMicMuted -> "Mic Muted"
                state.isAudioLiveHuman -> "You are Live"
                state.takenOver -> "Joining…"
                else -> "Take Over"
            }
            setTextColor(WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = dp(context, 48)
            contentDescription = if (state.isAudioLiveHuman) "Mute or unmute microphone" else "Take over this call"
            background = rippleRounded(context, FOREST_GREEN, FOREST_GREEN_MID, radiusDp = 14f)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (tag == TAG_TAKEOVER_BTN && text != "Take Over" && text != "Joining…") {
                    onToggleMicMute()
                } else {
                    onTakeOver()
                }
            }
        }
        val endBtn = TextView(context).apply {
            text = "End"
            setTextColor(WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = dp(context, 48)
            contentDescription = "End live call overlay"
            background = rippleRounded(context, WARM_CORAL, CORAL_TINT, radiusDp = 14f)
            isClickable = true
            isFocusable = true
            setOnClickListener { onEnd() }
        }
        actionRow.addView(
            takeOverBtn,
            LinearLayout.LayoutParams(0, dp(context, 48), 1.45f).apply { rightMargin = dp(context, 10) }
        )
        actionRow.addView(
            endBtn,
            LinearLayout.LayoutParams(0, dp(context, 48), 1f)
        )
        card.addView(
            actionRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(context, 6) }
        )

        return card
    }

    fun updateLiveExpandedCard(context: Context, root: View, state: OverlayState) {
        val timerText = root.findViewWithTag<TextView>(TAG_TIMER_TEXT)
        val statusPrefix = when {
            state.isAudioLiveHuman -> "You are Live"
            state.takenOver -> "Taking Over"
            else -> "Live AI Screening"
        }
        timerText?.text = "$statusPrefix · ${state.formattedTimer}"
        root.findViewWithTag<TextView>(TAG_AUDIO_ROUTE_PILL)?.text = state.audioRouteLabel
        root.findViewWithTag<TextView>(TAG_TAKEOVER_BTN)?.apply {
            text = when {
                state.isAudioLiveHuman && state.isMicMuted -> "Mic Muted"
                state.isAudioLiveHuman -> "You are Live"
                state.takenOver -> "Joining…"
                else -> "Take Over"
            }
        }

        val list = root.findViewWithTag<LinearLayout>(TAG_TRANSCRIPT_LIST)
        if (list != null) {
            list.removeAllViews()
            populateTranscriptTurns(context, list, state.visibleTurns)
        }
        val scroll = root.findViewWithTag<ScrollView>(TAG_TRANSCRIPT_SCROLL)
        scroll?.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    fun buildLiveMinimizedBubble(
        context: Context,
        state: OverlayState,
        onExpand: () -> Unit
    ): View {
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            contentDescription = "Expand EchoAssist live call transcript"
            minimumHeight = dp(context, 56)
            minimumWidth = dp(context, 56)
            background = roundedShape(context, FOREST_GREEN, radiusDp = 99f, strokeColor = SAGE_BORDER, strokeDp = 1.5f)
            elevation = dpF(context, 10f)
            setPadding(dp(context, 14), dp(context, 10), dp(context, 16), dp(context, 10))
            isClickable = true
            isFocusable = true
        }

        val dotWrap = FrameLayout(context)
        val halo = View(context).apply {
            background = roundedShape(context, 0x66E8F1EC, radiusDp = 99f)
        }
        val core = View(context).apply {
            background = roundedShape(context, SAGE_TINT, radiusDp = 99f)
        }
        dotWrap.addView(halo, FrameLayout.LayoutParams(dp(context, 16), dp(context, 16), Gravity.CENTER))
        dotWrap.addView(core, FrameLayout.LayoutParams(dp(context, 8), dp(context, 8), Gravity.CENTER))
        startPulseAnimation(halo)
        pill.addView(dotWrap, LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)).apply { rightMargin = dp(context, 8) })

        val timer = TextView(context).apply {
            tag = TAG_BUBBLE_TIMER
            text = state.formattedTimer
            setTextColor(WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        pill.addView(timer)
        pill.setOnClickListener { onExpand() }
        return pill
    }

    fun updateMinimizedBubble(root: View, state: OverlayState) {
        root.findViewWithTag<TextView>(TAG_BUBBLE_TIMER)?.text = state.formattedTimer
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachVerticalDrag(
        view: View,
        windowManager: WindowManager,
        params: WindowManager.LayoutParams,
        allowHorizontal: Boolean = false,
        invertVertical: Boolean = false,
        onTap: (() -> Unit)? = null
    ) {
        var startRawX = 0f
        var startRawY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        val slop = dpF(view.context, 8f)

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    if (abs(dx) > slop || abs(dy) > slop) {
                        dragged = true
                        if (allowHorizontal) params.x = startX + dx.toInt()
                        val deltaY = if (invertVertical) -dy.toInt() else dy.toInt()
                        params.y = (startY + deltaY).coerceAtLeast(dp(view.context, 24))
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        onTap?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun populateTranscriptTurns(
        context: Context,
        container: LinearLayout,
        turns: List<com.example.data.model.TranscriptTurn>
    ) {
        if (turns.isEmpty()) {
            val empty = TextView(context).apply {
                text = "Listening for caller…"
                setTextColor(MUTED_SLATE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 8))
            }
            container.addView(empty)
            return
        }
        turns.forEachIndexed { index, turn ->
            val isAi = turn.speaker == Speaker.AI
            val isSystem = turn.speaker == Speaker.SYSTEM
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (isAi) Gravity.END else Gravity.START
            }
            val label = when (turn.speaker) {
                Speaker.AI -> "AI · "
                Speaker.CALLER -> "Caller · "
                Speaker.USER -> "You · "
                Speaker.SYSTEM -> ""
            }
            val bubble = TextView(context).apply {
                text = "$label${turn.message}"
                setTextColor(
                    when {
                        isAi -> FOREST_GREEN
                        isSystem -> MUTED_SLATE
                        else -> CHARCOAL_INK
                    }
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isSystem) 11.5f else 12.5f)
                background = roundedShape(
                    context,
                    when {
                        isAi -> SAGE_TINT
                        isSystem -> CREAM_SURFACE_VARIANT
                        else -> CREAM_CANVAS
                    },
                    radiusDp = 12f
                )
                setPadding(dp(context, 10), dp(context, 6), dp(context, 10), dp(context, 6))
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index < turns.lastIndex) bottomMargin = dp(context, 6)
            }
            row.addView(bubble, lp)
            container.addView(row)
        }
    }

    private fun startPulseAnimation(view: View) {
        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 0.85f, 1.38f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.85f, 1.38f)
        val alpha = PropertyValuesHolder.ofFloat(View.ALPHA, 0.85f, 0.18f)
        ObjectAnimator.ofPropertyValuesHolder(view, scaleX, scaleY, alpha).apply {
            duration = 1200L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun roundedShape(
        context: Context,
        color: Int,
        radiusDp: Float,
        strokeColor: Int? = null,
        strokeDp: Float = 0f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = dpF(context, radiusDp)
        if (strokeColor != null && strokeDp > 0f) {
            setStroke(dp(context, strokeDp.toInt().coerceAtLeast(1)), strokeColor)
        }
    }

    private fun rippleRounded(
        context: Context,
        fillColor: Int,
        rippleColor: Int,
        radiusDp: Float,
        strokeColor: Int? = null,
        strokeDp: Float = 0f
    ): RippleDrawable {
        val content = roundedShape(context, fillColor, radiusDp, strokeColor, strokeDp)
        val mask = roundedShape(context, WHITE, radiusDp)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    fun dpF(context: Context, value: Float): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            context.resources.displayMetrics
        )

    private const val TAG_TIMER_TEXT = "overlay_timer_text"
    private const val TAG_BUBBLE_TIMER = "overlay_bubble_timer"
    private const val TAG_TAKEOVER_BTN = "overlay_takeover_btn"
    private const val TAG_AUDIO_ROUTE_PILL = "overlay_audio_route_pill"
    private const val TAG_TRANSCRIPT_LIST = "overlay_transcript_list"
    private const val TAG_TRANSCRIPT_SCROLL = "overlay_transcript_scroll"
}
