package io.github.wahdanz.deskpanel.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import java.util.Locale

/** Built-in 5×7 LED dot-matrix font (no external font files). */
object PixelFont {
    const val WIDTH = 5
    const val HEIGHT = 7

    val glyphs: Map<Char, List<String>> = mapOf(
        '0' to listOf(
            ".###.",
            "#...#",
            "#..##",
            "#.#.#",
            "##..#",
            "#...#",
            ".###.",
        ),
        '1' to listOf(
            "..#..",
            ".##..",
            "..#..",
            "..#..",
            "..#..",
            "..#..",
            ".###.",
        ),
        '2' to listOf(
            ".###.",
            "#...#",
            "....#",
            "..##.",
            ".#...",
            "#....",
            "#####",
        ),
        '3' to listOf(
            ".###.",
            "#...#",
            "....#",
            "..##.",
            "....#",
            "#...#",
            ".###.",
        ),
        '4' to listOf(
            "...#.",
            "..##.",
            ".#.#.",
            "#..#.",
            "#####",
            "...#.",
            "...#.",
        ),
        '5' to listOf(
            "#####",
            "#....",
            "####.",
            "....#",
            "....#",
            "#...#",
            ".###.",
        ),
        '6' to listOf(
            ".###.",
            "#....",
            "####.",
            "#...#",
            "#...#",
            "#...#",
            ".###.",
        ),
        '7' to listOf(
            "#####",
            "....#",
            "...#.",
            "..#..",
            ".#...",
            ".#...",
            ".#...",
        ),
        '8' to listOf(
            ".###.",
            "#...#",
            "#...#",
            ".###.",
            "#...#",
            "#...#",
            ".###.",
        ),
        '9' to listOf(
            ".###.",
            "#...#",
            "#...#",
            ".####",
            "....#",
            "...#.",
            ".##..",
        ),
        ':' to listOf(
            ".....",
            "..#..",
            "..#..",
            ".....",
            "..#..",
            "..#..",
            ".....",
        ),
        ' ' to listOf(
            ".....",
            ".....",
            ".....",
            ".....",
            ".....",
            ".....",
            ".....",
        ),
        '·' to listOf(
            ".....",
            ".....",
            ".....",
            "..#..",
            ".....",
            ".....",
            ".....",
        ),
        '%' to listOf(
            "##..#",
            "##.#.",
            "..#..",
            "..#..",
            ".#.##",
            "#..##",
            ".....",
        ),
        '°' to listOf(
            ".##..",
            "#..#.",
            ".##..",
            ".....",
            ".....",
            ".....",
            ".....",
        ),
        '-' to listOf(
            ".....",
            ".....",
            ".....",
            "#####",
            ".....",
            ".....",
            ".....",
        ),
        'A' to listOf(
            ".###.",
            "#...#",
            "#...#",
            "#####",
            "#...#",
            "#...#",
            "#...#",
        ),
        'B' to listOf(
            "####.",
            "#...#",
            "#...#",
            "####.",
            "#...#",
            "#...#",
            "####.",
        ),
        'C' to listOf(
            ".###.",
            "#...#",
            "#....",
            "#....",
            "#....",
            "#...#",
            ".###.",
        ),
        'D' to listOf(
            "####.",
            "#...#",
            "#...#",
            "#...#",
            "#...#",
            "#...#",
            "####.",
        ),
        'E' to listOf(
            "#####",
            "#....",
            "#....",
            "####.",
            "#....",
            "#....",
            "#####",
        ),
        'F' to listOf(
            "#####",
            "#....",
            "#....",
            "####.",
            "#....",
            "#....",
            "#....",
        ),
        'G' to listOf(
            ".###.",
            "#...#",
            "#....",
            "#..##",
            "#...#",
            "#...#",
            ".###.",
        ),
        'H' to listOf(
            "#...#",
            "#...#",
            "#...#",
            "#####",
            "#...#",
            "#...#",
            "#...#",
        ),
        'I' to listOf(
            ".###.",
            "..#..",
            "..#..",
            "..#..",
            "..#..",
            "..#..",
            ".###.",
        ),
        'J' to listOf(
            "..###",
            "...#.",
            "...#.",
            "...#.",
            "#..#.",
            "#..#.",
            ".##..",
        ),
        'K' to listOf(
            "#...#",
            "#..#.",
            "#.#..",
            "##...",
            "#.#..",
            "#..#.",
            "#...#",
        ),
        'L' to listOf(
            "#....",
            "#....",
            "#....",
            "#....",
            "#....",
            "#....",
            "#####",
        ),
        'M' to listOf(
            "#...#",
            "##.##",
            "#.#.#",
            "#...#",
            "#...#",
            "#...#",
            "#...#",
        ),
        'N' to listOf(
            "#...#",
            "##..#",
            "#.#.#",
            "#..##",
            "#...#",
            "#...#",
            "#...#",
        ),
        'O' to listOf(
            ".###.",
            "#...#",
            "#...#",
            "#...#",
            "#...#",
            "#...#",
            ".###.",
        ),
        'P' to listOf(
            "####.",
            "#...#",
            "#...#",
            "####.",
            "#....",
            "#....",
            "#....",
        ),
        'Q' to listOf(
            ".###.",
            "#...#",
            "#...#",
            "#...#",
            "#.#.#",
            "#..#.",
            ".##.#",
        ),
        'R' to listOf(
            "####.",
            "#...#",
            "#...#",
            "####.",
            "#.#..",
            "#..#.",
            "#...#",
        ),
        'S' to listOf(
            ".####",
            "#....",
            "#....",
            ".###.",
            "....#",
            "....#",
            "####.",
        ),
        'T' to listOf(
            "#####",
            "..#..",
            "..#..",
            "..#..",
            "..#..",
            "..#..",
            "..#..",
        ),
        'U' to listOf(
            "#...#",
            "#...#",
            "#...#",
            "#...#",
            "#...#",
            "#...#",
            ".###.",
        ),
        'V' to listOf(
            "#...#",
            "#...#",
            "#...#",
            "#...#",
            "#...#",
            ".#.#.",
            "..#..",
        ),
        'W' to listOf(
            "#...#",
            "#...#",
            "#...#",
            "#...#",
            "#.#.#",
            "##.##",
            "#...#",
        ),
        'X' to listOf(
            "#...#",
            "#...#",
            ".#.#.",
            "..#..",
            ".#.#.",
            "#...#",
            "#...#",
        ),
        'Y' to listOf(
            "#...#",
            "#...#",
            ".#.#.",
            "..#..",
            "..#..",
            "..#..",
            "..#..",
        ),
        'Z' to listOf(
            "#####",
            "....#",
            "...#.",
            "..#..",
            ".#...",
            "#....",
            "#####",
        ),
    )

    fun glyphFor(ch: Char): List<String> =
        glyphs[ch.uppercaseChar()] ?: glyphs.getValue(' ')
}

/**
 * Draws [text] as a 5×7 LED dot-matrix with square dots, a 1-dot character gap, and unlit dots at 8% alpha.
 */
@Composable
fun PixelText(text: String, dot: Dp, color: Color, modifier: Modifier = Modifier) {
    val upper = text.uppercase(Locale.ROOT)
    val count = upper.length
    if (count == 0) return
    val totalCols = count * (PixelFont.WIDTH + 1) - 1
    val step = dot * 1.25f
    val gap = dot * 0.25f
    val totalW = step * totalCols - gap
    val totalH = step * PixelFont.HEIGHT - gap
    val unlit = color.copy(alpha = 0.08f)

    Canvas(modifier = modifier.size(totalW, totalH)) {
        val dotPx = dot.toPx()
        val stepPx = step.toPx()
        val dotSize = Size(dotPx, dotPx)
        for (ci in 0 until count) {
            val glyph = PixelFont.glyphFor(upper[ci])
            val baseCol = ci * (PixelFont.WIDTH + 1)
            for (r in 0 until PixelFont.HEIGHT) {
                val row = glyph[r]
                val y = r * stepPx
                for (c in 0 until PixelFont.WIDTH) {
                    val x = (baseCol + c) * stepPx
                    drawRect(
                        color = if (row[c] == '#') color else unlit,
                        topLeft = Offset(x, y),
                        size = dotSize,
                    )
                }
            }
        }
    }
}
