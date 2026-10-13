package dev.omalauncher.agent

import android.animation.ValueAnimator
import android.graphics.BlurMaskFilter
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
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.R
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.sentenceCase

/** The glow's colors, as the voice view's waveform has them. */
private val GLOW = intArrayOf(0xFF4F8BFF.toInt(), 0xFFA66BFF.toInt(), 0xFFFF6B9A.toInt(), 0xFFFFB45C.toInt(), 0xFF4F8BFF.toInt())

/**
 * What the agent shows over other apps while it uses the phone, as AI assistants do: a pill at the top saying what it's
 * doing, colors running round its edge while it works, a tap on which opens the chat ([onOpen]), with a button that
 * stops the agent there and then ([onStop]); and its questions as a card with the options to tap.
 * Main thread only.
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
                runCatching { wm.removeView(it) }
            }
            pill = null
            return
        }
        val p = pill ?: pill().also { add(it, top(touchable = true)) }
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
        val view =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(20), px(18), px(20), px(10))
                // The chat's question card over any app: the theme's surface, a hairline to stand off what's under it.
                background = rounded(Palette.surface.toArgb(), 28f, stroke = Palette.border.toArgb())
                addView(label(title, 14f, Palette.accent.toArgb(), bold = true))
                addView(label(question, 18f, Palette.foreground.toArgb()).apply { setPadding(0, px(6), 0, px(14)) })
                for (option in options) {
                    addView(
                        label(option, 16f, Palette.foreground.toArgb()).apply {
                            background = rounded(Color.TRANSPARENT, 16f, stroke = Palette.border.toArgb())
                            gravity = Gravity.CENTER_VERTICAL
                            minHeight = px(48)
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
                    // The chat has the same options, not a field for another answer: it only opens it.
                    label(if (options.isEmpty()) "Answer in the chat" else "Open the chat", 14f, Palette.accent.toArgb(), bold = true).apply {
                        gravity = Gravity.CENTER
                        minHeight = px(48)
                        setOnClickListener {
                            dismissAsk()
                            onAnswer(null)
                        }
                    },
                )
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

    /** Lets touches through the pill while the agent's own gesture runs, so it can't land on the pill. */
    fun passThrough(on: Boolean) {
        val p = pill ?: return
        val params = p.layoutParams as WindowManager.LayoutParams
        params.flags = if (on) params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        runCatching { wm.updateViewLayout(p, params) }
    }

    fun dismissAsk() {
        card?.let { runCatching { wm.removeView(it) } }
        card = null
    }

    private fun pill() =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // 48 tall, Stop's tap filling its height, inside the room its glow takes.
            setPadding(px(16 + GLOW_ROOM), px(GLOW_ROOM), px(4 + GLOW_ROOM), px(GLOW_ROOM))
            minimumHeight = px(48 + 2 * GLOW_ROOM)
            background = GlowEdge(Palette.surface.toArgb(), Palette.border.toArgb(), dp)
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

/** Room round the pill for its glow, in dp. */
private const val GLOW_ROOM = 8

/**
 * The pill's background: the theme's surface, and while [on] colors running round its edge, a blurred stroke and a
 * thin bright one, read as a glow; off, a hairline to stand off the app under it. It keeps [GLOW_ROOM] round it free.
 */
private class GlowEdge(
    private val fill: Int,
    private val border: Int,
    private val dp: Float,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blur = BlurMaskFilter(5 * dp, BlurMaskFilter.Blur.NORMAL)
    private val spin = Matrix()
    private val box = RectF()
    private var angle = 0f
    private var colors: SweepGradient? = null
    private val turn =
        ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 3000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                angle = it.animatedValue as Float
                invalidateSelf()
            }
        }

    /** Whether the colors run; set false before the pill goes, so the animation stops with it. */
    var on = false
        set(value) {
            field = value
            if (value) turn.start() else turn.cancel()
            invalidateSelf()
        }

    override fun onBoundsChange(bounds: Rect) {
        colors = SweepGradient(bounds.exactCenterX(), bounds.exactCenterY(), GLOW, null)
    }

    override fun draw(canvas: Canvas) {
        box.set(bounds)
        box.inset(GLOW_ROOM * dp, GLOW_ROOM * dp)
        val r = box.height() / 2
        if (on) {
            spin.setRotate(angle, box.centerX(), box.centerY())
            colors?.setLocalMatrix(spin)
            paint.shader = colors
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4 * dp
            paint.alpha = 200
            paint.maskFilter = blur
            canvas.drawRoundRect(box, r, r, paint)
            paint.maskFilter = null
        }
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = fill
        canvas.drawRoundRect(box, r, r, paint)
        paint.style = Paint.Style.STROKE
        if (on) {
            paint.shader = colors
            paint.alpha = 255
            paint.strokeWidth = 2 * dp
        } else {
            paint.color = border
            paint.strokeWidth = dp
        }
        canvas.drawRoundRect(box, r, r, paint)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
