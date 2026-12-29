package io.github.lazydroidhost.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** What the antennas of the droid turn into, to show where in the app somebody is. */
enum class Pose { PLAIN, STATISTICS, CONNECT, SETTINGS, LOG }

/** The droid of the logo (brand/lazydroidhost-logo.svg). [asleep], it's grey, with its eyes closed. Only decoration: words next to it say the same. */
@Composable
fun Droid(modifier: Modifier = Modifier, pose: Pose = Pose.PLAIN, asleep: Boolean = false, size: Dp = 64.dp) {
    val body = if (asleep) palette.asleepDroid else palette.droid
    val eyes = if (asleep) palette.asleepEyes else palette.eyes
    Canvas(modifier.size(size)) {
        // The logo is drawn on a square of 64.
        scale(this.size.width / 64f, Offset.Zero) {
            antennas(pose, body, asleep)
            drawRoundRect(body, Offset(9f, 20f), Size(46f, 30f), CornerRadius(9f))
            if (asleep) {
                line("M18 33q5 5 10 0M36 33q5 5 10 0", eyes, 4f)
                line("M51 5h8l-8 9h8", body, 2.5f)
            } else {
                // It looks up at the chart, or along the lines of the log.
                val x = if (pose == Pose.LOG) -3f else 0f
                val y = if (pose == Pose.STATISTICS) -2.5f else 0f
                for (at in listOf(23f, 41f)) drawCircle(eyes, 4.3f, Offset(at + x, 34f + y))
            }
        }
    }
}

private fun DrawScope.antennas(pose: Pose, color: Color, asleep: Boolean) = when (pose) {
    Pose.PLAIN, Pose.LOG -> line("M24 14v6M40 14v6", color, 4f)
    Pose.STATISTICS -> line("M20 15v4M32 9v10M44 4v15", color, 6f)
    Pose.CONNECT -> {
        line("M24 14v6M40 14v6", color, 4f)
        // Asleep, it sends nothing.
        if (!asleep) line("M18.5 13a6 6 0 0 1 11 0M34.5 13a6 6 0 0 1 11 0M14.5 9.5a11 11 0 0 1 6-5M49.5 9.5a11 11 0 0 0-6-5", color, 2.5f)
        Unit
    }
    Pose.SETTINGS -> {
        line("M24 5v14M40 5v14", color, 3f)
        drawCircle(color, 4.5f, Offset(24f, 13f))
        drawCircle(color, 4.5f, Offset(40f, 8f))
    }
}

private val paths = HashMap<String, Path>()

/** Only drawn on the main thread, so a plain map is enough. */
private fun DrawScope.line(path: String, color: Color, width: Float) =
    drawPath(paths.getOrPut(path) { PathParser().parsePathString(path).toPath() }, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
