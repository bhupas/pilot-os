package dev.omalauncher.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.R
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.sentenceCase

/**
 * What the agent shows over other apps while it uses the phone, in the launcher's own look: a pill at the top saying
 * what it's doing, the accent running round its edge while it works, a tap on which opens the chat ([onOpen]), with a
 * button that stops the agent there and then ([onStop]); and its questions as a card that comes up from the bottom as
 * the launcher's sheets do, its options as rows to tap. Main thread only.
 */
class AgentOverlay(
    private val context: Context,
    private val onOpen: () -> Unit,
    private val onStop: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(WindowManager::class.java)
    private val dp = context.resources.displayMetrics.density
    private var pill: LinearLayout? = null
    private var card: View? = null

    /** What the agent said last while it works, quiet under the pill; taps go through it to the app. */
    private var bubble: TextView? = null

    /** Its reply when the turn is over, from the bottom as the question card. */
    private var replyCard: View? = null
    private val hide = Runnable { show(null) }

    /** The launcher's font, Google Sans Flex, so the pill and the card read as the chat does. */
    private val font = runCatching { context.resources.getFont(R.font.google_sans_flex) }.getOrNull()

    /** What the pill says now, if it's up. */
    var text: String? = null
        private set

    /** Shows [text] in the pill, glowing, or removes it; [done] turns it into a moment's "done" that then goes. */
    fun show(
        text: String?,
        done: Boolean = false,
    ) {
        main.removeCallbacks(hide)
        this.text = text
        if (text == null) {
            pill?.let {
                (it.background as GlowEdge).on = false
                // Up and away, as it came.
                it.animate().cancel()
                it.animate().alpha(0f).translationY(-px(8).toFloat()).setDuration(EXIT_MS).setInterpolator(AccelerateInterpolator()).withEndAction { runCatching { wm.removeView(it) } }
            }
            pill = null
            return
        }
        val p =
            pill ?: pill().also {
                add(it, top(touchable = true))
                // Down into place from just above it.
                it.alpha = 0f
                it.translationY = -px(8).toFloat()
                it.animate().alpha(1f).translationY(0f).setDuration(ENTER_MS).setInterpolator(DecelerateInterpolator(2f))
            }
        pill = p
        (p.getChildAt(1) as TextView).text = sentenceCase(text)
        p.getChildAt(2).visibility = if (done) View.GONE else View.VISIBLE
        p.getChildAt(0).apply {
            (background as GradientDrawable).setColor((if (done) Palette.green else Palette.accent).toArgb())
            animate().cancel()
            alpha = 1f
            if (!done) pulse(this)
        }
        (p.background as GlowEdge).on = !done
        if (done) main.postDelayed(hide, 5000)
    }

    /**
     * The agent's [question] as a card at the bottom, over whatever app is in front, with [options] to tap and a way to
     * the chat; [onAnswer] gets the option, or null for the chat. Replaces a card already up.
     */
    fun ask(
        title: String,
        question: String,
        options: List<String>,
        onAnswer: (String?) -> Unit,
    ) {
        dismissAsk()
        said(null)
        dismissReply()
        val view =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(20), px(10), px(20), px(16))
                // As the launcher's sheets: the theme's surface, its top corners round, a hairline to stand off the app under it.
                background = rounded(Palette.surface.toArgb(), 28f, stroke = Palette.border.toArgb())
                // The sheets' handle.
                addView(
                    View(context).apply { background = rounded(Palette.muted.toArgb(), 2f) },
                    LinearLayout.LayoutParams(px(36), px(4)).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        bottomMargin = px(14)
                    },
                )
                addView(label(sentenceCase(title), 14f, Palette.accent.toArgb(), bold = true))
                addView(label(question, 18f, Palette.foreground.toArgb()).apply { setPadding(0, px(4), 0, px(14)) })
                for (option in options) {
                    addView(
                        label(option, 16f, Palette.foreground.toArgb()).apply {
                            // Outlined, tonal while pressed, as the chat's own options.
                            background = pressable(rounded(Color.TRANSPARENT, 16f, stroke = Palette.border.toArgb()), rounded(Palette.tonal.toArgb(), 16f))
                            gravity = Gravity.CENTER_VERTICAL
                            minHeight = px(52)
                            setPadding(px(16), px(12), px(16), px(12))
                            setOnClickListener {
                                dismissAsk()
                                onAnswer(option)
                            }
                        },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(8) },
                    )
                }
                addView(
                    // The chat has the same options, not a field for another answer: it only opens it. A tonal pill, as
                    // the launcher's second buttons are.
                    label(if (options.isEmpty()) "Answer in the chat" else "Open the chat", 15f, Palette.foreground.toArgb(), bold = true).apply {
                        background = pressable(rounded(Palette.tonal.toArgb(), 24f), rounded(Palette.accent.copy(alpha = 0.35f).toArgb(), 24f))
                        gravity = Gravity.CENTER
                        minHeight = px(48)
                        setPadding(px(24), 0, px(24), 0)
                        setOnClickListener {
                            dismissAsk()
                            onAnswer(null)
                        }
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        gravity = Gravity.END
                        topMargin = px(6)
                    },
                )
                // Up from the bottom, as a sheet comes.
                alpha = 0f
                translationY = px(80).toFloat()
                animate().alpha(1f).translationY(0f).setDuration(ENTER_MS).setInterpolator(DecelerateInterpolator(2f))
            }
        add(
            view,
            base(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, touchable = true).apply {
                gravity = Gravity.BOTTOM
                // Clear of the screen's edges and the navigation bar.
                horizontalMargin = 0.04f
                y = px(36)
            },
        )
        card = view
    }

    /**
     * What the agent says while it works on the phone, under the pill, as a quiet card that taps pass through, so it
     * never takes the agent's own taps; null takes it away. A new line replaces the last.
     */
    fun said(text: String?) {
        if (text.isNullOrBlank()) {
            bubble?.let { away(it, up = true) }
            bubble = null
            return
        }
        val b =
            bubble ?: label("", 15f, Palette.foreground.toArgb()).apply {
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = context.resources.displayMetrics.widthPixels * 7 / 8
                setPadding(px(18), px(12), px(18), px(12))
                background = rounded(Palette.surface.toArgb(), 20f, stroke = Palette.border.toArgb())
            }.also {
                add(it, top(touchable = false).apply { y += px(64) })
                it.alpha = 0f
                it.translationY = -px(8).toFloat()
                it.animate().alpha(1f).translationY(0f).setDuration(ENTER_MS).setInterpolator(DecelerateInterpolator(2f))
                bubble = it
            }
        b.text = text
    }

    /**
     * The agent's [text] when its turn is over and the user is in another app: a card from the bottom, as a sheet,
     * with the way to the chat ([onOpen]) and a close; it stays until one is tapped or the chat opens.
     */
    fun replied(
        title: String,
        text: String,
    ) {
        said(null)
        dismissAsk()
        dismissReply()
        val view =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(20), px(10), px(20), px(16))
                background = rounded(Palette.surface.toArgb(), 28f, stroke = Palette.border.toArgb())
                addView(
                    View(context).apply { background = rounded(Palette.muted.toArgb(), 2f) },
                    LinearLayout.LayoutParams(px(36), px(4)).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        bottomMargin = px(14)
                    },
                )
                addView(label(sentenceCase(title), 14f, Palette.accent.toArgb(), bold = true))
                addView(
                    label(text, 16f, Palette.foreground.toArgb()).apply {
                        maxLines = 10
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, px(6), 0, px(14))
                        setLineSpacing(0f, 1.15f)
                    },
                )
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.END or Gravity.CENTER_VERTICAL
                        addView(
                            label("Close", 15f, Palette.muted.toArgb(), bold = true).apply {
                                gravity = Gravity.CENTER
                                minHeight = px(48)
                                setPadding(px(16), 0, px(16), 0)
                                setOnClickListener { dismissReply() }
                            },
                        )
                        addView(
                            label("Open chat", 15f, Palette.foreground.toArgb(), bold = true).apply {
                                background = pressable(rounded(Palette.tonal.toArgb(), 24f), rounded(Palette.accent.copy(alpha = 0.35f).toArgb(), 24f))
                                gravity = Gravity.CENTER
                                minHeight = px(48)
                                setPadding(px(24), 0, px(24), 0)
                                setOnClickListener {
                                    dismissReply()
                                    onOpen()
                                }
                            },
                            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = px(8) },
                        )
                    },
                )
                alpha = 0f
                translationY = px(80).toFloat()
                animate().alpha(1f).translationY(0f).setDuration(ENTER_MS).setInterpolator(DecelerateInterpolator(2f))
            }
        add(
            view,
            base(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, touchable = true).apply {
                gravity = Gravity.BOTTOM
                horizontalMargin = 0.04f
                y = px(36)
            },
        )
        replyCard = view
    }

    /** Takes the reply away: read, or the chat opened. */
    fun dismissReply() {
        replyCard?.let { away(it, up = false) }
        replyCard = null
    }

    /** Fades [view] out up or down, as it came, then removes it. */
    private fun away(
        view: View,
        up: Boolean,
    ) {
        view.animate().cancel()
        view.animate().alpha(0f).translationY((if (up) -px(8) else px(80)).toFloat()).setDuration(EXIT_MS).setInterpolator(AccelerateInterpolator())
            .withEndAction { runCatching { wm.removeView(view) } }
    }

    /** Lets touches through the pill while the agent's own gesture runs, so it can't land on the pill. */
    fun passThrough(on: Boolean) {
        val p = pill ?: return
        val params = p.layoutParams as WindowManager.LayoutParams
        params.flags = if (on) params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        runCatching { wm.updateViewLayout(p, params) }
    }

    fun dismissAsk() {
        card?.let {
            it.animate().cancel()
            it.animate().alpha(0f).translationY(px(80).toFloat()).setDuration(EXIT_MS).setInterpolator(AccelerateInterpolator()).withEndAction { runCatching { wm.removeView(it) } }
        }
        card = null
    }

    private fun pill() =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // 48 tall, Stop's tap filling its height, inside the room its glow takes.
            setPadding(px(16 + GLOW_ROOM), px(GLOW_ROOM), px(4 + GLOW_ROOM), px(GLOW_ROOM))
            minimumHeight = px(48 + 2 * GLOW_ROOM)
            background = GlowEdge(Palette.surface.toArgb(), Palette.border.toArgb(), Palette.accent.toArgb(), dp)
            setOnClickListener { onOpen() }
            addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL } }, LinearLayout.LayoutParams(px(9), px(9)).apply { marginEnd = px(10) })
            addView(
                label("", 14f, Palette.foreground.toArgb()).apply {
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    // Room before Stop, or before the pill's end once it's done.
                    setPadding(0, 0, px(12), 0)
                    maxWidth = context.resources.displayMetrics.widthPixels * 3 / 5
                },
            )
            addView(
                View(context).apply {
                    // Stop as the chat's: a 36 disc holding a rounded square, inside a 48 tap.
                    val disc = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Palette.foreground.toArgb())
                    }
                    background = InsetDrawable(LayerDrawable(arrayOf(disc, InsetDrawable(rounded(Palette.background.toArgb(), 3f), px(12)))), px(6))
                    contentDescription = "Stop the agent"
                    setOnClickListener {
                        if (dev.omalauncher.ui.Haptics.allowed(small = false)) performHapticFeedback(if (android.os.Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.REJECT else android.view.HapticFeedbackConstants.LONG_PRESS)
                        onStop()
                        show(null)
                    }
                },
                LinearLayout.LayoutParams(px(48), px(48)),
            )
        }

    private fun pulse(dot: View) {
        dot.animate().alpha(0.25f).setDuration(600).withEndAction {
            dot.animate().alpha(1f).setDuration(600).withEndAction { if (dot.isAttachedToWindow && text != null) pulse(dot) }
        }
    }

    private fun label(
        text: String,
        size: Float,
        color: Int,
        bold: Boolean = false,
    ) = TextView(context).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        typeface = font ?: if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        // One variable font: its weight is an axis.
        if (font != null) setFontVariationSettings("'wght' ${if (bold) 600 else 400}")
    }

    private fun rounded(
        color: Int,
        radius: Float,
        stroke: Int? = null,
    ) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius * dp
        stroke?.let { setStroke(px(1), it) }
    }

    private fun px(v: Int) = (v * dp).toInt()

    /** [normal], and [pressed] while a finger is on it. */
    private fun pressable(
        normal: Drawable,
        pressed: Drawable,
    ) = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), pressed)
        addState(intArrayOf(), normal)
    }

    private fun add(
        view: View,
        params: WindowManager.LayoutParams,
    ) = runCatching { wm.addView(view, params) }

    private fun base(
        width: Int,
        height: Int,
        touchable: Boolean,
    ) = WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    )

    /** Just below the status bar. */
    private fun top(touchable: Boolean) =
        base(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, touchable).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            val bar = context.resources.getIdentifier("status_bar_height", "dimen", "android").takeIf { it != 0 }?.let(context.resources::getDimensionPixelSize)
            y = (bar ?: px(34)) + px(8 - GLOW_ROOM)
        }
}

/** Room round the pill for its edge, in dp. */
private const val GLOW_ROOM = 8

/** How long the pill and the card take to come and to go, in ms: the launcher's short moves. */
private const val ENTER_MS = 260L
private const val EXIT_MS = 180L

/**
 * The pill's background: the theme's surface, and while [on] the accent running round its edge, a comet fading out
 * behind; off, a hairline to stand off the app under it. It keeps [GLOW_ROOM] round it free.
 */
private class GlowEdge(
    private val fill: Int,
    private val border: Int,
    private val accent: Int,
    private val dp: Float,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spin = Matrix()
    private val box = RectF()
    private var angle = 0f
    private var colors: SweepGradient? = null
    private val turn =
        ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 1600
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                angle = it.animatedValue as Float
                invalidateSelf()
            }
        }

    /** Whether the accent runs; set false before the pill goes, so the animation stops with it. */
    var on = false
        set(value) {
            field = value
            if (value) turn.start() else turn.cancel()
            invalidateSelf()
        }

    override fun onBoundsChange(bounds: Rect) {
        val clear = accent and 0x00FFFFFF
        colors = SweepGradient(bounds.exactCenterX(), bounds.exactCenterY(), intArrayOf(clear, clear, accent, clear), floatArrayOf(0f, 0.55f, 0.98f, 1f))
    }

    override fun draw(canvas: Canvas) {
        box.set(bounds)
        box.inset(GLOW_ROOM * dp, GLOW_ROOM * dp)
        val r = box.height() / 2
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = fill
        canvas.drawRoundRect(box, r, r, paint)
        paint.style = Paint.Style.STROKE
        paint.color = border
        paint.strokeWidth = dp
        canvas.drawRoundRect(box, r, r, paint)
        if (on) {
            spin.setRotate(angle, box.centerX(), box.centerY())
            colors?.setLocalMatrix(spin)
            paint.shader = colors
            paint.strokeWidth = 2 * dp
            canvas.drawRoundRect(box, r, r, paint)
        }
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
