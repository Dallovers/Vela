package com.dallovers.phoneagent

import android.accessibilityservice.AccessibilityService
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Pure formatting & layout decision helpers for [QuestionOverlay], kept free of Android types
 * so JVM unit tests verify header context labels and compact side-by-side option layout rules.
 */
internal object OverlayFormattingRules {
    fun headerTitle(sessionTitle: String, prompt: String, secondaryHint: Boolean = false): String {
        val combined = "$sessionTitle $prompt"
        val appTag = when {
            "学习通" in combined -> "学习通"
            "微信" in combined -> "微信"
            "抖音" in combined -> "抖音"
            "日历" in combined -> "日历"
            "设置" in combined -> "系统设置"
            else -> sessionTitle.replace(Regex("\\s+"), " ").trim().take(10).ifBlank { "当前任务" }
        }
        val channel = if (secondaryHint || "副屏" in combined) "Vela 副屏询问" else "Vela 待你确认"
        return "$channel · $appTag"
    }

    /** Use side-by-side 2-column pills only when there are exactly 2 concise options (<= 9 chars). */
    fun shouldUseTwoColumnOptions(options: List<String>, fontScale: Float = 1.0f): Boolean {
        if (options.size != 2 || fontScale > 1.2f) return false
        return options.all { it.trim().length in 1..9 && '\n' !in it }
    }
}

/** Human-only controls bound to one persisted question, independent of the foreground activity. */
internal class QuestionOverlay(
    private val service: AccessibilityService,
    private val controller: AgentController,
) {
    private val wm get() = service.getSystemService(WindowManager::class.java)
    private val ime get() = service.getSystemService(InputMethodManager::class.java)
    private var root: View? = null
    private var pulseAnimator: ObjectAnimator? = null
    private var identity: Pair<String, String>? = null
    private var collapsed = false
    private var retryAt = 0L
    private var notBefore = 0L
    private var attachedAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val reconcile = Runnable { render(controller.state.value) }
    val visible: Boolean
        get() = root?.let {
            it.isAttachedToWindow && it.windowVisibility == View.VISIBLE && it.getGlobalVisibleRect(Rect())
        } == true

    private fun dp(value: Int) = (value * service.resources.displayMetrics.density).toInt()

    fun render(state: AgentState, rebuild: Boolean = false) {
        val session = state.pendingPhoneQuestion()
        val question = session?.question
        if (session == null || question == null) {
            clear()
            controller.overlayStatus("没有待答问题")
            return
        }
        handler.removeCallbacks(reconcile)
        val next = session.id to question.id
        if (identity != next || rebuild) {
            removeWindow()
            if (identity != next) collapsed = false
            identity = next
            retryAt = 0
        }
        if (!state.connected) {
            clear()
            return
        }
        if (!service.getSystemService(PowerManager::class.java).isInteractive ||
            service.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        ) {
            removeWindow()
            report(session, "等待解锁屏幕显示问题", "overlay_waiting_unlock")
            handler.postDelayed(reconcile, 3000)
            return
        }
        val now = SystemClock.uptimeMillis()
        if (visible) {
            report(
                session,
                if (collapsed) "问题已收起，点浮层展开" else "待答浮层已显示",
                if (collapsed) "overlay_collapsed" else "overlay_shown",
            )
            handler.postDelayed(reconcile, 2000)
            return
        }
        if (root != null) {
            if (now - attachedAt < 1200) {
                handler.postDelayed(reconcile, 250)
                return
            }
            removeWindow()
            retryAt = now + 2500
            report(session, "等待系统显示浮层，也可点通知回答", "overlay_not_visible")
        }
        if (now < retryAt) {
            handler.postDelayed(reconcile, retryAt - now)
            return
        }

        val dark = when (controller.appearance()) {
            "dark" -> true
            "light" -> false
            else -> service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }

        // Vela Design Tokens (Tactile Ceramic Light & Midnight Signal Dark)
        val surfaceCard = if (dark) Color.rgb(18, 34, 51) else Color.rgb(255, 253, 249)
        val surfaceElevated = if (dark) Color.rgb(26, 47, 68) else Color.rgb(239, 234, 224)
        val outlineSubtle = if (dark) Color.rgb(38, 66, 94) else Color.rgb(226, 220, 208)
        val textPrimary = if (dark) Color.rgb(238, 243, 248) else Color.rgb(22, 34, 46)
        val textSecondary = if (dark) Color.rgb(148, 168, 188) else Color.rgb(86, 101, 115)
        val mintPulse = if (dark) Color.rgb(46, 229, 165) else Color.rgb(14, 159, 114)
        val onMintPulse = if (dark) Color.rgb(5, 41, 29) else Color.rgb(255, 255, 255)
        val mintContainer = if (dark) Color.rgb(16, 58, 51) else Color.rgb(223, 246, 236)
        val onMintContainer = if (dark) Color.rgb(139, 245, 204) else Color.rgb(9, 92, 66)

        fun roundedShape(fill: Int, radiusDp: Int, strokeColor: Int = 0, strokeWidthDp: Int = 0) =
            GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(radiusDp).toFloat()
                if (strokeWidthDp > 0) setStroke(dp(strokeWidthDp), strokeColor)
            }

        fun guardedClick(view: View, action: () -> Unit) {
            view.filterTouchesWhenObscured = true
            view.isClickable = true
            view.isFocusable = true
            view.setOnClickListener {
                if (SystemClock.uptimeMillis() >= notBefore && identity == next && current(next)) {
                    action()
                }
            }
        }

        fun createBreathingDot(): View = View(service).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(mintPulse)
            }
            pulseAnimator?.cancel()
            pulseAnimator = ObjectAnimator.ofFloat(this, View.ALPHA, 1f, 0.35f).apply {
                duration = 900L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                start()
            }
        }

        fun pillAction(
            text: String,
            primaryStyle: Boolean,
            compact: Boolean = false,
            action: () -> Unit,
        ) = TextView(service).apply {
            this.text = text
            textSize = if (compact) 12.5f else 14.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (primaryStyle) onMintPulse else textPrimary)
            val padH = if (compact) dp(12) else dp(16)
            val padV = if (compact) dp(6) else dp(11)
            setPadding(padH, padV, padH, padV)
            minimumHeight = if (compact) dp(34) else dp(44)
            background = if (primaryStyle) {
                roundedShape(mintPulse, 999)
            } else {
                roundedShape(surfaceElevated, 999, outlineSubtle, 1)
            }
            guardedClick(this, action)
        }

        val secondaryActive = state.secondaryPracticeStatus.isNotBlank()
        val headerLabel = OverlayFormattingRules.headerTitle(session.title, question.prompt, secondaryActive)

        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            val padH = if (collapsed) dp(14) else dp(18)
            val padV = if (collapsed) dp(10) else dp(16)
            setPadding(padH, padV, padH, padV)
            elevation = dp(14).toFloat()
            background = roundedShape(
                fill = surfaceCard,
                radiusDp = if (collapsed) 999 else 24,
                strokeColor = if (dark) Color.argb(115, 46, 229, 165) else outlineSubtle,
                strokeWidthDp = 1,
            )
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = "Vela 待答浮层"
        }

        if (collapsed) {
            val capsuleRow = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            capsuleRow.addView(createBreathingDot(), LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(10) })
            capsuleRow.addView(
                TextView(service).apply {
                    text = headerLabel
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(textPrimary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) },
            )
            capsuleRow.addView(
                pillAction("展开 ⌃", primaryStyle = true, compact = true) {
                    collapsed = false
                    render(controller.state.value, true)
                }
            )
            guardedClick(card) {
                collapsed = false
                render(controller.state.value, true)
            }
            card.addView(capsuleRow)
        } else {
            // 1. Header bar: breathing mint dot + "Vela 副屏询问 · 学习通" + pause & collapse actions
            val header = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(createBreathingDot(), LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(9) })
            header.addView(
                TextView(service).apply {
                    text = headerLabel
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(textPrimary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            header.addView(
                TextView(service).apply {
                    text = "稍后"
                    textSize = 12.5f
                    setTextColor(textSecondary)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    guardedClick(this) { controller.dismissQuestion(session.id, question.id, "暂停") }
                }
            )
            header.addView(
                TextView(service).apply {
                    text = "收起 ⌄"
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(onMintContainer)
                    setPadding(dp(11), dp(6), dp(11), dp(6))
                    background = roundedShape(mintContainer, 999)
                    guardedClick(this) {
                        collapsed = true
                        render(controller.state.value, true)
                    }
                }
            )
            card.addView(header)

            // 2. Scrollable content area (capped at 52% screen height for small screens & IME)
            val body = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(10), 0, 0)
            }
            val scroller = object : ScrollView(service) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val limit = (service.resources.displayMetrics.heightPixels * 0.52f).toInt()
                    val offered = View.MeasureSpec.getSize(heightMeasureSpec)
                    val max = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED) {
                        limit
                    } else {
                        minOf(limit, offered)
                    }
                    super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST))
                }
            }.apply {
                isFillViewport = false
                isVerticalScrollBarEnabled = false
                addView(body)
            }
            card.addView(scroller)

            // Prompt text
            body.addView(
                TextView(service).apply {
                    text = question.prompt
                    textSize = 16f
                    setTextColor(textPrimary)
                    setLineSpacing(dp(3).toFloat(), 1.08f)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                },
            )

            // Expandable reason chip when available
            if (question.reason.isNotBlank()) {
                val reasonView = TextView(service).apply {
                    text = question.reason
                    textSize = 13f
                    setTextColor(textSecondary)
                    setLineSpacing(dp(2).toFloat(), 1.05f)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = roundedShape(surfaceElevated, 12)
                    visibility = View.GONE
                }
                val reasonToggle = TextView(service).apply {
                    text = "查看询问原因 ▾"
                    textSize = 12.5f
                    setTextColor(if (dark) mintPulse else Color.rgb(14, 74, 102))
                    setPadding(dp(2), dp(2), dp(8), dp(8))
                    guardedClick(this) {
                        val opening = reasonView.visibility == View.GONE
                        reasonView.visibility = if (opening) View.VISIBLE else View.GONE
                        text = if (opening) "收起询问原因 ▴" else "查看询问原因 ▾"
                    }
                }
                body.addView(reasonToggle)
                body.addView(
                    reasonView,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(10)
                    },
                )
            }

            // 3. Option pills (2-column compact row when 2 concise options, otherwise stacked full-width)
            if (question.options.isNotEmpty()) {
                val fontScale = service.resources.configuration.fontScale
                if (OverlayFormattingRules.shouldUseTwoColumnOptions(question.options, fontScale)) {
                    val row = LinearLayout(service).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    question.options.forEachIndexed { idx, option ->
                        row.addView(
                            pillAction(option, primaryStyle = idx == 0) {
                                submit(session.id, question.id, option)
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (idx == 0) marginEnd = dp(8)
                            },
                        )
                    }
                    body.addView(
                        row,
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(10)
                        },
                    )
                } else {
                    question.options.forEachIndexed { idx, option ->
                        body.addView(
                            pillAction(option, primaryStyle = idx == 0) {
                                submit(session.id, question.id, option)
                            },
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(8)
                            },
                        )
                    }
                }
            }

            // 4. Inline "自己说..." rounded input dock (aligned with Midnight Signal visual spec)
            val savedDraft = controller.loadDraft(session.id, question.id)
            val inputContainer = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(10), dp(8))
                background = roundedShape(surfaceElevated, 18, outlineSubtle, 1)
            }

            val input = EditText(service).apply {
                hint = "输入补充要求…"
                textSize = 14.5f
                setTextColor(textPrimary)
                setHintTextColor(textSecondary)
                background = null
                setPadding(dp(2), dp(4), dp(2), dp(4))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                filters = arrayOf(InputFilter.LengthFilter(4000))
                minLines = 1
                maxLines = 4
                setText(savedDraft)
                visibility = View.GONE
            }

            val sendBtn = pillAction("发送", primaryStyle = true, compact = true) {
                submit(session.id, question.id, input.text.toString())
            }.apply {
                visibility = View.GONE
                isEnabled = input.text.isNotBlank()
                alpha = if (input.text.isNotBlank()) 1f else 0.45f
            }

            val collapsedInputPrompt = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val promptHint = TextView(service).apply {
                text = if (savedDraft.isBlank()) "自己说…" else "草稿：${savedDraft.replace('\n', ' ').take(22)}"
                textSize = 14f
                setTextColor(if (savedDraft.isBlank()) textSecondary else textPrimary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(4), dp(4), dp(8), dp(4))
            }
            val openEditorBadge = TextView(service).apply {
                text = if (savedDraft.isBlank()) "键盘输入" else "继续编辑"
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (dark) mintPulse else Color.rgb(14, 74, 102))
                setPadding(dp(8), dp(4), dp(6), dp(4))
            }
            collapsedInputPrompt.addView(promptHint, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            collapsedInputPrompt.addView(openEditorBadge)

            val editorRow = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
                visibility = View.GONE
            }
            editorRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            editorRow.addView(sendBtn)

            fun activateTextInput() {
                collapsedInputPrompt.visibility = View.GONE
                editorRow.visibility = View.VISIBLE
                input.visibility = View.VISIBLE
                sendBtn.visibility = View.VISIBLE
                root?.let { view ->
                    val params = view.layoutParams as WindowManager.LayoutParams
                    params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                        WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                    wm.updateViewLayout(view, params)
                }
                input.requestFocus()
                input.setSelection(input.text?.length ?: 0)
                fun openKeyboard(attempt: Int) {
                    if (root !== card || !current(next)) return
                    if (!input.hasWindowFocus() && attempt < 10) {
                        input.postDelayed({ openKeyboard(attempt + 1) }, 80)
                    } else {
                        input.requestFocus()
                        ime.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
                        scroller.postDelayed({ if (root === card) scroller.fullScroll(View.FOCUS_DOWN) }, 250)
                    }
                }
                input.postDelayed({ openKeyboard(0) }, 120)
            }

            guardedClick(collapsedInputPrompt) { activateTextInput() }
            inputContainer.addView(collapsedInputPrompt)
            inputContainer.addView(editorRow)
            body.addView(inputContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (current(next)) controller.saveDraft(session.id, question.id, s?.toString().orEmpty())
                    val hasText = !s.isNullOrBlank()
                    sendBtn.isEnabled = hasText
                    sendBtn.alpha = if (hasText) 1f else 0.45f
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
            input.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_DONE && input.text.isNotBlank()) {
                    if (SystemClock.uptimeMillis() >= notBefore) submit(session.id, question.id, input.text.toString())
                    true
                } else {
                    false
                }
            }
        }

        val width = minOf(service.resources.displayMetrics.widthPixels - dp(24), dp(428))
        val parameters = WindowManager.LayoutParams(
            width,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(28)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        runCatching { wm.addView(card, parameters) }.onSuccess {
            root = card
            attachedAt = SystemClock.uptimeMillis()
            notBefore = attachedAt + 350
            // 260ms smooth bottom slide-in entrance per Vela motion spec
            card.translationY = dp(36).toFloat()
            card.alpha = 0.15f
            card.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(260L)
                .setInterpolator(DecelerateInterpolator())
                .start()
            handler.postDelayed(reconcile, 280)
        }.onFailure {
            pulseAnimator?.cancel()
            pulseAnimator = null
            retryAt = SystemClock.uptimeMillis() + 3000
            report(session, "浮层尚未显示，可点通知回答", "overlay_failed")
            handler.postDelayed(reconcile, 3000)
        }
    }

    private fun report(session: TaskSession, message: String, event: String) =
        controller.questionWindowStatus(session, message, event)

    private fun current(id: Pair<String, String>): Boolean = controller.state.value.sessions.any {
        it.id == id.first && it.question?.id == id.second && it.status == SessionStatus.NEEDS_USER
    }

    private fun submit(sessionId: String, questionId: String, answer: String) {
        if (!controller.answerQuestion(sessionId, questionId, answer)) {
            Toast.makeText(service, "这个问题已处理，或答复未能保存，请再查看一下", Toast.LENGTH_SHORT).show()
        }
    }

    fun clear() {
        handler.removeCallbacks(reconcile)
        removeWindow()
        identity = null
        collapsed = false
        retryAt = 0
    }

    fun conceal() {
        removeWindow()
        render(controller.state.value)
    }

    fun screenAvailable() = render(controller.state.value)

    private fun removeWindow() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        root?.let { view ->
            view.animate().cancel()
            view.windowToken?.let { ime.hideSoftInputFromWindow(it, 0) }
            view.clearFocus()
            runCatching { wm.removeViewImmediate(view) }
        }
        root = null
    }
}
