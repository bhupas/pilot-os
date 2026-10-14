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
import android.os.SystemClock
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
                away(it, up = true)
            }
            pill = null
            return
        }
        val p =
            pill ?: pill().also {
                // One size the whole time, across the screen, so its words don't jump as they change.
                add(it, top(touchable = true).apply { width = context.resources.displayMetrics.widthPixels - px(24 - 2 * GLOW_ROOM) })
                enter(it, up = true)
            }
        pill = p
        p.status.text = sentenceCase(text)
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
        card =
            sheet(title, "$title needs you", question, lines = 6) {
                // Each option a tonal pill across the card, as the chat's own choices.
                for (option in options) {
                    addView(
                        label(option, 16f, Palette.foreground.toArgb(), bold = true).apply {
                            background = pressable(rounded(Palette.tonal.toArgb(), 24f), rounded(Palette.accent.copy(alpha = 0.35f).toArgb(), 24f))
                            gravity = Gravity.CENTER_VERTICAL
                            minHeight = px(52)
                            setPadding(px(20), px(12), px(20), px(12))
                            setOnClickListener {
                                dismissAsk()
                                onAnswer(option)
                            }
                        },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(8) },
                    )
                }
                // The chat has the same options, not a field for another answer: it only opens it.
                addView(
                    actions((if (options.isEmpty()) "Answer in the chat" else "Open the chat") to {
                        dismissAsk()
                        onAnswer(null)
                    }),
                )
            }
    }

    /**
     * What the agent says while it works on the phone, in the pill under what it's doing, so the two read as one; null
     * puts back the line it starts with. A new line replaces the last.
     */
    fun said(text: String?) {
        pill?.message?.text = text?.takeIf { it.isNotBlank() } ?: WORKING
    }

    private val LinearLayout.status get() = (getChildAt(1) as LinearLayout).getChildAt(0) as TextView
    private val LinearLayout.message get() = (getChildAt(1) as LinearLayout).getChildAt(1) as TextView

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
        // One popup, not two: the card says it's done, so the pill goes rather than turning to "done" over it.
        show(null)
        val mute = iconButton(R.drawable.overlay_mute, "Stop reading aloud") { dev.omalauncher.ui.Voice.stop() }
        replyCard =
            sheet(title, "$title replied", text, lines = 8, end = listOf(mute)) {
                addView(
                    actions(
                        "Close" to {
                            dev.omalauncher.ui.Voice.stop()
                            dismissReply()
                        },
                        primary = "Open chat" to {
                            dismissReply()
                            onOpen()
                        },
                    ),
                )
            }
        // Mute while the reply is read aloud, and only then: the reading starts a moment after the card comes.
        val shown = replyCard
        // Until the reading ends, or 15 s if it never starts (voice replies off): not for as long as the card stays up.
        val until = SystemClock.uptimeMillis() + 15_000
        var heard = false
        fun follow() {
            if (replyCard !== shown) return
            val speaking = dev.omalauncher.ui.Voice.speaking != null
            heard = heard || speaking
            mute.visibility = if (speaking) View.VISIBLE else View.GONE
            if (speaking || (!heard && SystemClock.uptimeMillis() < until)) main.postDelayed(::follow, 250)
        }
        mute.visibility = View.GONE
        follow()
    }

    /** Takes the reply away: read, or the chat opened. */
    fun dismissReply() {
        replyCard?.let { away(it, up = false) }
        replyCard = null
    }

    /**
     * A sheet from the bottom over the app in front, as the launcher's own (TileSheet) and Google's: the theme's solid
     * surface, its top rounded, then the assistant's mark ([title]'s initial, in the accent, as home's glance
     * card shows it) by [heading] with small buttons at the end ([end]), [text] at reading size (up to [lines]), and
     * [content] under it. The reply and the question share it, so they read alike.
     */
    private fun sheet(
        title: String,
        heading: String,
        text: String,
        lines: Int,
        end: List<View> = emptyList(),
        content: LinearLayout.() -> Unit,
    ): View {
        // Down to the screen's edge, under the navigation bar, as a sheet is: its words kept above it.
        val navigation = context.resources.getIdentifier("navigation_bar_height", "dimen", "android").takeIf { it != 0 }?.let(context.resources::getDimensionPixelSize) ?: 0
        val view =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(24), px(24), px(16), px(16) + navigation)
                background =
                    GradientDrawable().apply {
                        setColor(Palette.surface.toArgb())
                        cornerRadii = FloatArray(8) { if (it < 4) 28 * dp else 0f }
                        setStroke(px(1), Palette.border.toArgb())
                    }
                // Taps on it stay on it, off the app under it. No handle: it isn't dragged, its buttons close it.
                isClickable = true
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            label(title.take(1).uppercase(), 17f, Palette.accent.toArgb(), bold = true).apply {
                                gravity = Gravity.CENTER
                                background =
                                    GradientDrawable().apply {
                                        shape = GradientDrawable.OVAL
                                        setColor(Palette.accent.copy(alpha = 0.14f).toArgb())
                                    }
                            },
                            LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(14) },
                        )
                        addView(
                            label(heading, 20f, Palette.foreground.toArgb(), bold = true).apply {
                                isSingleLine = true
                                ellipsize = TextUtils.TruncateAt.END
                            },
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                        )
                        for (button in end) addView(button, LinearLayout.LayoutParams(px(44), px(44)))
                    },
                )
                addView(
                    label(text, 16f, Palette.foreground.toArgb()).apply {
                        maxLines = lines
                        ellipsize = TextUtils.TruncateAt.END
                        setLineSpacing(0f, 1.2f)
                        setPadding(0, px(14), px(8), px(16))
                    },
                )
                val under =
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, 0, px(8), 0)
                        content()
                    }
                addView(under, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
        enter(view, up = false)
        add(
            view,
            base(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, touchable = true).apply {
                gravity = Gravity.BOTTOM
                if (android.os.Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
            },
        )
        return view
    }

    /** A small round button for a card's end, a glyph in the foreground: mute, close. */
    private fun iconButton(
        icon: Int,
        description: String,
        onClick: () -> Unit,
    ) = android.widget.ImageView(context).apply {
        setImageResource(icon)
        imageTintList = android.content.res.ColorStateList.valueOf(Palette.foreground.toArgb())
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        setPadding(px(11), px(11), px(11), px(11))
        background = pressable(rounded(Color.TRANSPARENT, 22f), rounded(Palette.tonal.toArgb(), 22f))
        contentDescription = description
        setOnClickListener { onClick() }
    }

    /**
     * A sheet's last row, as Google's: a quiet text button ([secondary]), and the main one ([primary]) as a filled pill
     * beside it, both at the end.
     */
    private fun actions(
        secondary: Pair<String, () -> Unit>,
        primary: Pair<String, () -> Unit>? = null,
    ) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        addView(
            label(secondary.first, 15f, Palette.accent.toArgb(), bold = true).apply {
                background = pressable(rounded(Color.TRANSPARENT, 24f), rounded(Palette.tonal.toArgb(), 24f))
                gravity = Gravity.CENTER
                minHeight = px(48)
                setPadding(px(18), 0, px(18), 0)
                setOnClickListener { secondary.second() }
            },
        )
        primary?.let { (text, onClick) ->
            addView(
                label(text, 15f, Palette.background.toArgb(), bold = true).apply {
                    background = pressable(rounded(Palette.accent.toArgb(), 24f), rounded(Palette.accent.copy(alpha = 0.8f).toArgb(), 24f))
                    gravity = Gravity.CENTER
                    minHeight = px(48)
                    setPadding(px(24), 0, px(24), 0)
                    setOnClickListener { onClick() }
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = px(8) },
            )
        }
    }

    /** Fades [view] in, down into place from just above it ([up]) or up from the bottom, as a sheet comes. */
    private fun enter(
        view: View,
        up: Boolean,
    ) {
        view.alpha = 0f
        view.translationY = (if (up) -px(8) else px(80)).toFloat()
        view.animate().alpha(1f).translationY(0f).setDuration(ENTER_MS).setInterpolator(DecelerateInterpolator(2f))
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
        card?.let { away(it, up = false) }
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
            // What it's doing, then what it says, always two lines of it, so the pill never changes size.
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    // Room before Stop, or before the pill's end once it's done.
                    setPadding(0, px(6), px(12), px(6))
                    addView(
                        label("", 14f, Palette.foreground.toArgb()).apply {
                            isSingleLine = true
                            ellipsize = TextUtils.TruncateAt.END
                        },
                    )
                    addView(
                        label(WORKING, 13f, Palette.muted.toArgb()).apply {
                            minLines = 2
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, px(2), 0, 0)
                        },
                    )
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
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

/** The pill's second line until the agent says something. */
private const val WORKING = "Working on your phone…"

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
            if (value == field) return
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
        // A pill while it's one line; a rounded card, not an oval, once what the agent says makes it taller.
        val r = minOf(box.height() / 2, 24 * dp)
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
