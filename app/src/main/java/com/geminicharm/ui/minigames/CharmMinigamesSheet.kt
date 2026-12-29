package com.geminicharm.ui.minigames

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.geminicharm.model.AvatarPalette
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

private enum class MiniGameTab(val title: String) {
    SPINNER("Fidget"),
    PINBALL("Pinball"),
    PUZZLE("Puzzle")
}

@Composable
fun CharmMinigamesSheet(
    palette: AvatarPalette,
    pinballBest: Int,
    onHaptic: (Boolean) -> Unit,
    onScoreEarned: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember { mutableStateOf(MiniGameTab.SPINNER) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07080D))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Luna Arcade",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MiniGameTab.entries.forEach { tab ->
                FilterChip(
                    selected = activeTab == tab,
                    onClick = {
                        onHaptic(false)
                        activeTab = tab
                    },
                    label = { Text(tab.title) }
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            when (activeTab) {
                MiniGameTab.SPINNER -> FidgetSpinnerGame(palette, onHaptic, onScoreEarned)
                MiniGameTab.PINBALL -> CharmPinballGame(palette, pinballBest, onHaptic, onScoreEarned)
                MiniGameTab.PUZZLE -> GlowTilePuzzleGame(palette, onHaptic, onScoreEarned)
            }
        }
    }
}

@Composable
private fun FidgetSpinnerGame(
    palette: AvatarPalette,
    onHaptic: (Boolean) -> Unit,
    onScoreEarned: (Int, Int) -> Unit
) {
    var angle by remember { mutableFloatStateOf(0f) }
    var velocity by remember { mutableFloatStateOf(0f) }
    var totalSpins by remember { mutableIntStateOf(0) }
    var lastDetent by remember { mutableIntStateOf(0) }
    var lastTouchAngle by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(16L)
            if (abs(velocity) > 0.05f) {
                angle += velocity
                velocity *= 0.986f
                val detent = (angle / 60f).toInt()
                if (detent != lastDetent) {
                    lastDetent = detent
                    if (abs(velocity) < 18f) onHaptic(false)
                    if (detent % 6 == 0) {
                        totalSpins++
                        if (totalSpins % 10 == 0) onScoreEarned(0, 3)
                    }
                }
            } else {
                velocity = 0f
            }
        }
    }

    val rpm = (abs(velocity) * 60f / 360f * 60f).toInt()

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "$rpm RPM  •  $totalSpins spins",
            color = palette.core,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Flick the charm spinner for tactile clicks",
            color = Color(0xFF8B95B2),
            fontSize = 12.sp
        )

        Canvas(
            modifier = Modifier
                .size(270.dp)
                .pointerInput(Unit) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    detectDragGestures(
                        onDragStart = { start ->
                            lastTouchAngle = Math.toDegrees(
                                atan2((start.y - center.y).toDouble(), (start.x - center.x).toDouble())
                            ).toFloat()
                        },
                        onDrag = { change, _ ->
                            val pos = change.position
                            val cur = Math.toDegrees(
                                atan2((pos.y - center.y).toDouble(), (pos.x - center.x).toDouble())
                            ).toFloat()
                            var delta = cur - lastTouchAngle
                            if (delta > 180f) delta -= 360f
                            if (delta < -180f) delta += 360f
                            angle += delta
                            velocity = (velocity * 0.4f + delta * 1.35f).coerceIn(-48f, 48f)
                            lastTouchAngle = cur
                        }
                    )
                }
        ) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val armLen = size.minDimension * 0.31f

            // Glow halo based on speed
            val glowAlpha = (abs(velocity) / 40f).coerceIn(0.08f, 0.45f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(palette.primary.copy(alpha = glowAlpha), Color.Transparent),
                    center = c,
                    radius = size.minDimension * 0.48f
                ),
                radius = size.minDimension * 0.48f,
                center = c
            )

            rotate(degrees = angle, pivot = c) {
                for (i in 0 until 3) {
                    val rad = Math.toRadians((i * 120).toDouble())
                    val lobe = Offset(
                        c.x + cos(rad).toFloat() * armLen,
                        c.y + sin(rad).toFloat() * armLen
                    )
                    drawLine(
                        brush = Brush.linearGradient(listOf(palette.secondary, palette.primary)),
                        start = c,
                        end = lobe,
                        strokeWidth = 34f
                    )
                    drawCircle(
                        brush = Brush.radialGradient(listOf(palette.core, palette.primary)),
                        radius = 44f,
                        center = lobe
                    )
                    drawCircle(color = Color(0xFF0B0D14), radius = 20f, center = lobe)
                }
                // Center bearing
                drawCircle(color = palette.secondary, radius = 38f, center = c)
                drawCircle(color = palette.core, radius = 16f, center = c)
            }
        }

        Button(
            onClick = {
                velocity = (if (velocity >= 0) 36f else -36f)
                onHaptic(true)
            },
            colors = ButtonDefaults.buttonColors(containerColor = palette.primary)
        ) {
            Text("Turbo Flick", color = Color.Black, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CharmPinballGame(
    palette: AvatarPalette,
    pinballBest: Int,
    onHaptic: (Boolean) -> Unit,
    onScoreEarned: (Int, Int) -> Unit
) {
    var ballX by remember { mutableFloatStateOf(0.5f) }
    var ballY by remember { mutableFloatStateOf(0.25f) }
    var vx by remember { mutableFloatStateOf(0.008f) }
    var vy by remember { mutableFloatStateOf(0.005f) }
    var paddleX by remember { mutableFloatStateOf(0.5f) }
    var score by remember { mutableIntStateOf(0) }
    var best by remember { mutableIntStateOf(pinballBest) }

    val bumpers = remember {
        listOf(
            Offset(0.28f, 0.28f),
            Offset(0.72f, 0.28f),
            Offset(0.50f, 0.46f)
        )
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(16L)
            vy += 0.00055f // gravity
            ballX += vx
            ballY += vy

            // Side walls
            if (ballX < 0.06f) {
                ballX = 0.06f
                vx = abs(vx) * 0.96f
            } else if (ballX > 0.94f) {
                ballX = 0.94f
                vx = -abs(vx) * 0.96f
            }
            if (ballY < 0.06f) {
                ballY = 0.06f
                vy = abs(vy) * 0.94f
            }

            // Bumper collisions
            bumpers.forEach { b ->
                val dx = ballX - b.x
                val dy = ballY - b.y
                val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (dist < 0.115f && dist > 0.001f) {
                    val nx = dx / dist
                    val ny = dy / dist
                    vx = nx * 0.022f
                    vy = ny * 0.022f
                    score += 25
                    if (score > best) best = score
                    onHaptic(false)
                }
            }

            // Paddle collision
            val paddleY = 0.88f
            if (ballY in (paddleY - 0.045f)..(paddleY + 0.03f) &&
                abs(ballX - paddleX) < 0.18f && vy > 0f
            ) {
                ballY = paddleY - 0.046f
                vy = -0.026f
                vx = ((ballX - paddleX) * 0.14f + (Random.nextFloat() - 0.5f) * 0.004f)
                    .coerceIn(-0.024f, 0.024f)
                score += 10
                if (score > best) best = score
                onHaptic(true)
            }

            // Missed ball -> respawn & record high score
            if (ballY > 1.03f) {
                if (score > 0) onScoreEarned(score, (score / 40).coerceIn(2, 20))
                score = 0
                ballX = 0.5f
                ballY = 0.18f
                vx = (Random.nextFloat() - 0.5f) * 0.016f
                vy = 0.004f
            }
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Score: $score   •   Best: $best",
            color = palette.core,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Slide along the bottom to bounce the Gemini orb",
            color = Color(0xFF8B95B2),
            fontSize = 12.sp
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.82f)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF0E101A))
                .border(1.dp, palette.primary.copy(alpha = 0.45f), RoundedCornerShape(24.dp))
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        paddleX = (change.position.x / size.width).coerceIn(0.16f, 0.84f)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // Bumpers
                bumpers.forEach { b ->
                    val center = Offset(b.x * w, b.y * h)
                    drawCircle(palette.secondary.copy(alpha = 0.25f), w * 0.095f, center)
                    drawCircle(palette.secondary, w * 0.068f, center)
                    drawCircle(palette.core, w * 0.028f, center)
                }

                // Glowing ball
                val ballCenter = Offset(ballX * w, ballY * h)
                drawCircle(palette.primary.copy(alpha = 0.35f), w * 0.06f, ballCenter)
                drawCircle(palette.core, w * 0.036f, ballCenter)

                // Paddle
                val pw = w * 0.32f
                val ph = h * 0.026f
                drawRoundRect(
                    color = palette.primary,
                    topLeft = Offset(paddleX * w - pw / 2f, 0.88f * h - ph / 2f),
                    size = Size(pw, ph),
                    cornerRadius = CornerRadius(ph / 2f, ph / 2f)
                )
            }
        }
    }
}

@Composable
private fun GlowTilePuzzleGame(
    palette: AvatarPalette,
    onHaptic: (Boolean) -> Unit,
    onScoreEarned: (Int, Int) -> Unit
) {
    fun makeShuffled(): List<Int> {
        val board = mutableListOf(1, 2, 3, 4, 5, 6, 7, 8, 0)
        var emptyIdx = 8
        repeat(45) {
            val r = emptyIdx / 3
            val c = emptyIdx % 3
            val neighbors = buildList {
                if (r > 0) add((r - 1) * 3 + c)
                if (r < 2) add((r + 1) * 3 + c)
                if (c > 0) add(r * 3 + (c - 1))
                if (c < 2) add(r * 3 + (c + 1))
            }
            val pick = neighbors.random()
            board[emptyIdx] = board[pick]
            board[pick] = 0
            emptyIdx = pick
        }
        return board
    }

    var tiles by remember { mutableStateOf(makeShuffled()) }
    var moves by remember { mutableIntStateOf(0) }
    val solved = tiles == listOf(1, 2, 3, 4, 5, 6, 7, 8, 0)

    LaunchedEffect(solved) {
        if (solved && moves > 0) {
            onHaptic(true)
            onScoreEarned(0, 15)
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (solved) "Solved in $moves moves!" else "Moves: $moves",
                color = if (solved) Color(0xFF3BF0C5) else palette.core,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            IconButton(
                onClick = {
                    tiles = makeShuffled()
                    moves = 0
                    onHaptic(false)
                },
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF181C2A))
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Shuffle", tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }

        Column(
            modifier = Modifier.size(252.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (r in 0 until 3) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (c in 0 until 3) {
                        val idx = r * 3 + c
                        val value = tiles[idx]
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    if (value == 0) Color(0xFF0D0F18)
                                    else palette.primary.copy(alpha = 0.22f)
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (value == 0) Color(0xFF1A1E2E) else palette.primary.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .clickable(enabled = value != 0) {
                                    val empty = tiles.indexOf(0)
                                    val er = empty / 3
                                    val ec = empty % 3
                                    if (abs(er - r) + abs(ec - c) == 1) {
                                        val next = tiles.toMutableList()
                                        next[empty] = value
                                        next[idx] = 0
                                        tiles = next
                                        moves++
                                        onHaptic(false)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (value != 0) {
                                Text(
                                    text = "$value",
                                    color = palette.core,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
