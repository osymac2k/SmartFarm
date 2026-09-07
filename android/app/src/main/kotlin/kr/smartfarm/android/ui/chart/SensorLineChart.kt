package kr.smartfarm.android.ui.chart

import androidx.compose.foundation.Canvas
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kr.smartfarm.android.ui.theme.Accent
import kr.smartfarm.android.ui.theme.Line
import kr.smartfarm.android.ui.theme.TextFaint
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** 차트에 그릴 점 하나. */
data class ChartPoint(val timeMillis: Long, val value: Float, val label: String)

/**
 * 센서 시계열 라인 차트.
 *
 * 외부 차트 라이브러리 없이 Canvas 로 직접 그린다(웹 대시보드와 같은 모양).
 */
@Composable
fun SensorLineChart(
    points: List<ChartPoint>,
    modifier: Modifier = Modifier,
    lineColor: Color = Accent,
) {
    val textMeasurer = rememberTextMeasurer()

    Canvas(modifier = modifier) {
        if (points.size < 2) return@Canvas

        val paddingLeft = 44.dp.toPx()
        val paddingRight = 8.dp.toPx()
        val paddingTop = 10.dp.toPx()
        val paddingBottom = 22.dp.toPx()

        val chartWidth = size.width - paddingLeft - paddingRight
        val chartHeight = size.height - paddingTop - paddingBottom
        if (chartWidth <= 0f || chartHeight <= 0f) return@Canvas

        val values = points.map { it.value }
        var min = values.min()
        var max = values.max()
        if (min == max) {
            min -= 1f
            max += 1f
        }
        val step = niceStep(max - min, 4)
        val axisMin = floor(min / step) * step
        val axisMax = kotlin.math.ceil(max / step) * step

        val tMin = points.first().timeMillis
        val tMax = points.last().timeMillis.takeIf { it != tMin } ?: (tMin + 1)

        fun x(time: Long): Float =
            paddingLeft + ((time - tMin).toFloat() / (tMax - tMin).toFloat()) * chartWidth

        fun y(value: Float): Float =
            paddingTop + chartHeight - ((value - axisMin) / (axisMax - axisMin)) * chartHeight

        // 가로 그리드와 Y축 라벨
        var gridValue = axisMin
        while (gridValue <= axisMax + 0.0001f) {
            val gridY = y(gridValue)
            drawLine(
                color = Line,
                start = Offset(paddingLeft, gridY),
                end = Offset(paddingLeft + chartWidth, gridY),
                strokeWidth = 1f,
            )
            drawAxisLabel(textMeasurer, formatAxis(gridValue), Offset(2f, gridY - 6.dp.toPx()))
            gridValue += step
        }

        // 영역 채우기
        val areaPath = Path().apply {
            moveTo(x(points.first().timeMillis), y(points.first().value))
            points.drop(1).forEach { point -> lineTo(x(point.timeMillis), y(point.value)) }
            lineTo(x(points.last().timeMillis), paddingTop + chartHeight)
            lineTo(x(points.first().timeMillis), paddingTop + chartHeight)
            close()
        }
        drawPath(
            path = areaPath,
            brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.30f), lineColor.copy(alpha = 0.02f)),
                startY = paddingTop,
                endY = paddingTop + chartHeight,
            ),
        )

        // 선
        val linePath = Path().apply {
            moveTo(x(points.first().timeMillis), y(points.first().value))
            points.drop(1).forEach { point -> lineTo(x(point.timeMillis), y(point.value)) }
        }
        drawPath(path = linePath, color = lineColor, style = Stroke(width = 2.dp.toPx()))

        // X축 라벨(처음/중간/끝)
        listOf(points.first(), points[points.size / 2], points.last()).forEachIndexed { index, point ->
            val anchorX = when (index) {
                0 -> paddingLeft
                1 -> paddingLeft + chartWidth / 2 - 16.dp.toPx()
                else -> paddingLeft + chartWidth - 34.dp.toPx()
            }
            drawAxisLabel(textMeasurer, point.label, Offset(anchorX, paddingTop + chartHeight + 4.dp.toPx()))
        }
    }
}

private fun DrawScope.drawAxisLabel(measurer: TextMeasurer, text: String, topLeft: Offset) {
    drawText(
        textMeasurer = measurer,
        text = text,
        topLeft = topLeft,
        style = TextStyle(color = TextFaint, fontSize = 9.sp),
    )
}

/** 축 눈금 간격을 사람이 읽기 좋은 값으로 고른다. */
internal fun niceStep(range: Float, targetTicks: Int): Float {
    if (range <= 0f) return 1f
    val rough = range / targetTicks
    val power = 10f.pow(floor(log10(rough.toDouble())).toFloat())
    return listOf(1f, 2f, 2.5f, 5f, 10f).firstOrNull { it * power >= rough }?.times(power) ?: (10f * power)
}

private fun formatAxis(value: Float): String =
    if (abs(value - value.toInt()) < 0.05f) value.toInt().toString() else "%.1f".format(value)
