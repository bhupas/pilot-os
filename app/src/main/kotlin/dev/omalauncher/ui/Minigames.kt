package dev.omalauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.random.Random

/** The games to pass the time while the agent works, played in the chat. */
val Minigames = listOf("2048", "Snake")

/** One of [Minigames], inline: swipe on its board to play. [area] sizes the board and its button; the board stays square. */
@Composable
fun Minigame(
    name: String,
    area: Modifier = Modifier.fillMaxWidth(),
) {
    when (name) {
        "2048" -> Game2048(area)
        "Snake" -> SnakeGame(area)
    }
}

/** 2048: swipe to slide and merge; the board is 4×4. */
@Composable
private fun Game2048(area: Modifier) {
    var board by remember { mutableStateOf(start2048()) }
    var score by remember { mutableStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText("Score $score", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        Column(
            area
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(Palette.surface)
                .padding(6.dp)
                .swipes { dir ->
                    val (nb, gained, moved) = move2048(board, dir)
                    if (moved) {
                        board = spawn2048(nb)
                        score += gained
                    }
                },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (r in 0 until 4) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in 0 until 4) {
                        val v = board[r * 4 + c]
                        Box(
                            Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(8.dp)).background(tile2048(v)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (v > 0) BasicText("$v", style = Mono.copy(color = if (v <= 4) Palette.foreground else Palette.background, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
                        }
                    }
                }
            }
        }
        GameAction("New game", area) {
            board = start2048()
            score = 0
        }
    }
}

private fun start2048() = spawn2048(spawn2048(IntArray(16)))

private fun spawn2048(b: IntArray): IntArray {
    val empty = b.indices.filter { b[it] == 0 }
    if (empty.isEmpty()) return b
    val nb = b.copyOf()
    nb[empty.random()] = if (Random.nextFloat() < 0.9f) 2 else 4
    return nb
}

private fun tile2048(v: Int): Color =
    when (v) {
        0 -> Palette.background.copy(alpha = 0.4f)
        2 -> Palette.border
        4 -> Palette.muted.copy(alpha = 0.5f)
        else -> Palette.accent.copy(alpha = (0.4f + v.toString().length * 0.12f).coerceAtMost(1f))
    }

/** Slides [board] one way; returns the new board, points gained, and whether anything moved. */
private fun move2048(
    board: IntArray,
    dir: Dir,
): Triple<IntArray, Int, Boolean> {
    val nb = board.copyOf()
    var gained = 0
    var moved = false
    fun at(
        line: Int,
        i: Int,
    ): Int =
        when (dir) {
            Dir.Left -> line * 4 + i
            Dir.Right -> line * 4 + (3 - i)
            Dir.Up -> i * 4 + line
            Dir.Down -> (3 - i) * 4 + line
        }
    for (line in 0 until 4) {
        val row = IntArray(4) { nb[at(line, it)] }
        val merged = slideLine(row) { gained += it }
        for (i in 0 until 4) {
            if (nb[at(line, i)] != merged[i]) moved = true
            nb[at(line, i)] = merged[i]
        }
    }
    return Triple(nb, gained, moved)
}

/** Compacts a 4-line toward index 0 and merges equal neighbours once. */
private fun slideLine(
    row: IntArray,
    onMerge: (Int) -> Unit,
): IntArray {
    val nums = row.filter { it != 0 }.toMutableList()
    var i = 0
    while (i < nums.size - 1) {
        if (nums[i] == nums[i + 1]) {
            nums[i] *= 2
            onMerge(nums[i])
            nums.removeAt(i + 1)
        }
        i++
    }
    return IntArray(4) { nums.getOrElse(it) { 0 } }
}

/** Snake on a 12×12 grid; swipe to steer. Eating grows it; a wall or itself ends the run. */
@Composable
private fun SnakeGame(area: Modifier) {
    val size = 12
    var snake by remember { mutableStateOf(listOf(26, 25, 24)) }
    var dir by remember { mutableStateOf(1) } // index delta: 1 right, -1 left, size down, -size up
    // The way it last moved: two quick swipes in one tick mustn't turn it back into itself.
    var moved by remember { mutableStateOf(1) }
    var food by remember { mutableStateOf(80) }
    var dead by remember { mutableStateOf(false) }
    var score by remember { mutableStateOf(0) }

    fun reset() {
        snake = listOf(26, 25, 24)
        dir = 1
        moved = 1
        food = 80
        dead = false
        score = 0
    }

    LaunchedEffect(dead) {
        while (!dead) {
            kotlinx.coroutines.delay(220)
            val head = snake.first()
            val row = head / size
            val next = head + dir
            moved = dir
            val wall =
                when (dir) {
                    // -1 / size is 0 in Kotlin: left off the top row's first cell needs its own check.
                    1, -1 -> next < 0 || next / size != row
                    else -> next < 0 || next >= size * size
                }
            if (wall || next in snake) {
                dead = true
            } else {
                val grew = next == food
                snake = (listOf(next) + snake).let { if (grew) it else it.dropLast(1) }
                if (grew) {
                    score++
                    food = (0 until size * size).filter { it !in snake }.random()
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText(if (dead) "Game over · score $score" else "Score $score", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        Column(
            area
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(Palette.surface)
                .padding(4.dp)
                .swipes { d ->
                    val delta = when (d) { Dir.Left -> -1; Dir.Right -> 1; Dir.Up -> -size; Dir.Down -> size }
                    // No reversing onto itself.
                    if (delta != -moved) dir = delta
                },
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (r in 0 until size) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (c in 0 until size) {
                        val cell = r * size + c
                        val color = when {
                            cell == snake.first() -> Palette.accent
                            cell in snake -> Palette.accent.copy(alpha = 0.6f)
                            cell == food -> Palette.red
                            else -> Palette.background.copy(alpha = 0.3f)
                        }
                        Box(Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(2.dp)).background(color))
                    }
                }
            }
        }
        // Always there, so both games are the same height.
        GameAction(if (dead) "Play again" else "New game", area) { reset() }
    }
}

/** A game's button under its board: a pill as wide as the board, 48 tall, its label in the accent as text buttons have it. */
@Composable
private fun GameAction(
    label: String,
    area: Modifier,
    onClick: () -> Unit,
) = BasicText(
    label,
    area.clip(CircleShape).background(Palette.surface).clickable(onClick = onClick).padding(vertical = 14.dp),
    style = Mono.copy(color = Palette.accent, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, textAlign = TextAlign.Center),
)

private enum class Dir { Left, Right, Up, Down }

/** Calls [onSwipe] once per swipe, as soon as it has gone far enough to tell its direction. */
private fun Modifier.swipes(onSwipe: (Dir) -> Unit) =
    pointerInput(Unit) {
        val far = 24.dp.toPx()
        var total = Offset.Zero
        var done = false
        detectDragGestures(onDragStart = {
            total = Offset.Zero
            done = false
        }) { change, drag ->
            change.consume()
            total += drag
            if (!done && total.getDistance() > far) {
                done = true
                swipeDir(total.x, total.y)?.let(onSwipe)
            }
        }
    }

private fun swipeDir(
    dx: Float,
    dy: Float,
): Dir? =
    when {
        abs(dx) < 8f && abs(dy) < 8f -> null
        abs(dx) > abs(dy) -> if (dx > 0) Dir.Right else Dir.Left
        else -> if (dy > 0) Dir.Down else Dir.Up
    }
