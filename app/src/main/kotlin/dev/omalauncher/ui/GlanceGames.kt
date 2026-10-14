package dev.omalauncher.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.random.Random

/** Where the glance card's games keep their best scores, across restarts. */
private fun bests(context: Context) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

/**
 * Every touch on a game, the moment it lands: a jump can't wait for the finger to lift. A tap is the game's (the card
 * under it would open search); swipes still turn the card and bring the app list.
 */
private fun Modifier.onTouch(touched: () -> Unit) =
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            touched()
            waitForUpOrCancellation()?.consume()
        }
    }

/**
 * Chrome's dinosaur game, as tall as the glance card: a touch starts it and jumps the cacti, which come faster and
 * faster; the score is how far it ran. A cactus hit ends the run; turning the page away drops it.
 */
@Composable
internal fun DinoGame() {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var best by remember { mutableIntStateOf(bests(context).getInt(DINO_BEST, 0)) }
    var playing by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) }
    val run = remember { DinoRun() }
    // Bumped every frame while it runs, so the canvas draws the run's new state.
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (playing) {
            withFrameNanos { now ->
                // At most a 20th of a second at once, so a dropped frame doesn't jump it through a cactus.
                val hit = run.step(((now - last) / 1e9f).coerceAtMost(0.05f))
                last = now
                frame = now
                if (hit) {
                    playing = false
                    over = true
                    haptics.reject()
                    if (run.score > best) {
                        best = run.score
                        bests(context).edit().putInt(DINO_BEST, best).apply()
                    }
                }
            }
        }
    }
    val dino = Palette.accent
    val cactus = Palette.foreground.copy(alpha = 0.75f)
    val ground = Palette.muted.copy(alpha = 0.5f)
    val eye = Palette.background
    Box(
        Modifier.fillMaxSize().onTouch {
            if (playing) {
                run.jump()
            } else {
                run.reset()
                over = false
                playing = true
            }
        },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            frame
            run.width = size.width / density
            val d = density
            val floor = size.height - 4.dp.toPx()
            drawLine(ground, Offset(0f, floor), Offset(size.width, floor), 1.dp.toPx())
            for (c in run.cacti) drawCactus(cactus, c[0] * d, floor, c[1] * d, c[2] * d)
            drawDino(dino, eye, DINO_X * d, floor - run.y * d, d, stride = if (playing && run.y == 0f) (run.distance / 7).toInt() % 2 else -1)
        }
        when {
            playing ->
                BasicText(
                    "${run.score}" + if (best > 0) "   best $best" else "",
                    Modifier.align(Alignment.TopEnd),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold),
                )
            else ->
                Column(Modifier.align(Alignment.CenterStart).padding(start = 48.dp, bottom = 10.dp)) {
                    BasicText(if (over) "Game over · ${run.score}" else "Dino", style = Mono.copy(fontWeight = FontWeight.Bold), maxLines = 1)
                    BasicText(
                        (if (over) "Tap to run again" else "Tap to run, tap to jump") + if (best > 0) " · best $best" else "",
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
        }
    }
}

/** The dinosaur, its feet at [bottom], facing right; [stride] 0 or 1 lifts one foot as it runs, -1 stands. */
private fun DrawScope.drawDino(
    color: Color,
    eye: Color,
    x: Float,
    bottom: Float,
    d: Float,
    stride: Int,
) {
    val r = CornerRadius(2 * d)
    drawRoundRect(color, Offset(x - 3 * d, bottom - 14 * d), Size(5 * d, 4 * d), r)
    drawRoundRect(color, Offset(x, bottom - 16 * d), Size(12 * d, 12 * d), CornerRadius(3 * d))
    drawRoundRect(color, Offset(x + 7 * d, bottom - 22 * d), Size(10 * d, 8 * d), r)
    drawCircle(eye, 1.3f * d, Offset(x + 14 * d, bottom - 19 * d))
    drawRect(color, Offset(x + 3 * d, bottom - (if (stride == 0) 6 else 4) * d), Size(2.5f * d, (if (stride == 0) 2 else 4) * d))
    drawRect(color, Offset(x + 8 * d, bottom - (if (stride == 1) 6 else 4) * d), Size(2.5f * d, (if (stride == 1) 2 else 4) * d))
}

/** A cactus [w] wide and [h] tall standing on [floor] at [x]: a stem, an arm up on each side at different heights. */
private fun DrawScope.drawCactus(
    color: Color,
    x: Float,
    floor: Float,
    w: Float,
    h: Float,
) {
    val stem = w * 0.5f
    val limb = stem * 0.55f
    val round = CornerRadius(limb / 2)
    drawRoundRect(color, Offset(x + (w - stem) / 2, floor - h), Size(stem, h), CornerRadius(stem / 2))
    // Left arm: out at 60% up, then up; right arm lower.
    drawRoundRect(color, Offset(x, floor - h * 0.6f), Size(w / 2, limb), round)
    drawRoundRect(color, Offset(x, floor - h * 0.85f), Size(limb, h * 0.3f), round)
    drawRoundRect(color, Offset(x + w / 2, floor - h * 0.42f), Size(w / 2, limb), round)
    drawRoundRect(color, Offset(x + w - limb, floor - h * 0.68f), Size(limb, h * 0.3f), round)
}

/** One run of [DinoGame], in dp and seconds: plain values, read by the canvas each frame. */
private class DinoRun {
    /** The track's width, from the canvas. */
    var width = 300f
    var distance = 0f
    var speed = START_SPEED

    /** The dino's height over the ground, and its speed upward. */
    var y = 0f
    var vy = 0f

    /** Each cactus: its left edge, width and height. */
    val cacti = ArrayList<FloatArray>()
    var gap = 0f

    val score get() = (distance / 10).toInt()

    fun reset() {
        distance = 0f
        speed = START_SPEED
        y = 0f
        vy = 0f
        cacti.clear()
        gap = 0f
    }

    fun jump() {
        if (y == 0f) vy = JUMP
    }

    /** Runs on for [dt] seconds; true if the dino ran into a cactus. */
    fun step(dt: Float): Boolean {
        distance += speed * dt
        speed = (speed + SPEED_UP * dt).coerceAtMost(MAX_SPEED)
        if (y > 0f || vy > 0f) {
            vy -= GRAVITY * dt
            y = (y + vy * dt).coerceAtLeast(0f)
            if (y == 0f) vy = 0f
        }
        for (c in cacti) c[0] -= speed * dt
        cacti.removeAll { it[0] + it[1] < 0f }
        // The next cactus once the last is far enough in; further apart as it speeds up, so each stays jumpable.
        if (cacti.isEmpty() || width - cacti.last()[0] >= gap) {
            cacti += floatArrayOf(width + 4f, 7f + Random.nextFloat() * 7f, 12f + Random.nextFloat() * 9f)
            gap = 110f + speed * 0.45f + Random.nextFloat() * 150f
        }
        // A little forgiveness at the edges, as the original has.
        return cacti.any { c -> c[0] < DINO_X + DINO_W - 3f && c[0] + c[1] > DINO_X + 3f && y < c[2] - 2f }
    }
}

private const val DINO_BEST = "glance_dino_best"
private const val DINO_X = 6f
private const val DINO_W = 16f
private const val START_SPEED = 170f
private const val MAX_SPEED = 420f
private const val SPEED_UP = 8f
private const val GRAVITY = 2400f
private const val JUMP = 400f

/**
 * How quick are you: a touch starts it, the light comes on after a moment nobody can guess, and the touch after that
 * says how long it took, in ms, with the best. Touching before the light is too soon.
 */
@Composable
internal fun ReactionGame() {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var best by remember { mutableIntStateOf(bests(context).getInt(REACTION_BEST, 0)) }
    var phase by remember { mutableIntStateOf(READY) }
    var litAt by remember { mutableLongStateOf(0L) }
    var took by remember { mutableIntStateOf(0) }
    LaunchedEffect(phase) {
        if (phase != WAITING) return@LaunchedEffect
        delay(Random.nextLong(1200, 3800))
        litAt = SystemClock.uptimeMillis()
        phase = LIT
    }
    val light by animateColorAsState(
        when (phase) {
            LIT -> Palette.accent
            SOON -> Palette.red
            else -> Palette.foreground.copy(alpha = 0.12f)
        },
        Motion.fade(),
        label = "light",
    )
    Row(
        Modifier.fillMaxSize().onTouch {
            when (phase) {
                WAITING -> {
                    phase = SOON
                    haptics.reject()
                }
                LIT -> {
                    took = (SystemClock.uptimeMillis() - litAt).toInt()
                    if (best == 0 || took < best) {
                        best = took
                        bests(context).edit().putInt(REACTION_BEST, took).apply()
                    }
                    phase = DONE
                    haptics.confirm()
                }
                else -> phase = WAITING
            }
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(light))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(
                when (phase) {
                    WAITING -> "Wait for the light…"
                    LIT -> "Now!"
                    SOON -> "Too soon"
                    DONE -> "$took ms"
                    else -> "Reaction"
                },
                style = Mono.copy(fontSize = if (phase == DONE) 20.sp else Mono.fontSize, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
            BasicText(
                when (phase) {
                    WAITING, LIT -> "Tap the moment it lights up"
                    else -> "Tap to " + (if (phase == READY) "start" else "go again") + if (best > 0) " · best $best ms" else ""
                },
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val REACTION_BEST = "glance_reaction_best"
private const val READY = 0
private const val WAITING = 1
private const val LIT = 2
private const val SOON = 3
private const val DONE = 4
