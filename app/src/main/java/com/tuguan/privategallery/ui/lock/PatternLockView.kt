package com.tuguan.privategallery.ui.lock

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.hypot

/**
 * 3x3 手势九宫格。至少连接 minPoints 个点才算一次有效手势。
 * errorSignal / clearSignal 变化时分别触发红色错误反馈和清空路径。
 */
@Composable
fun PatternLockView(
    modifier: Modifier = Modifier,
    minPoints: Int = 4,
    errorSignal: Int = 0,
    clearSignal: Int = 0,
    onPatternComplete: (List<Int>) -> Unit,
    onTooShort: () -> Unit = {}
) {
    var path by remember { mutableStateOf(listOf<Int>()) }
    var current by remember { mutableStateOf<Offset?>(null) }
    var showError by remember { mutableStateOf(false) }

    LaunchedEffect(errorSignal) {
        if (errorSignal > 0) {
            showError = true
            delay(700)
            showError = false
            path = emptyList()
            current = null
        }
    }

    LaunchedEffect(clearSignal) {
        if (clearSignal > 0) {
            path = emptyList()
            current = null
        }
    }

    val colors = MaterialTheme.colorScheme
    val normalColor = if (showError) Color(0xFFE53935) else colors.primary
    val fillColor = if (showError) Color(0xFFE53935) else colors.primary

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        path = emptyList()
                        hitTest(offset, size)?.let { path = listOf(it) }
                        current = offset
                    },
                    onDrag = { change, _ ->
                        hitTest(change.position, size)?.let { point ->
                            if (point !in path) path = path + point
                        }
                        current = change.position
                        change.consume()
                    },
                    onDragEnd = {
                        current = null
                        if (path.size >= minPoints) {
                            onPatternComplete(path)
                        } else {
                            onTooShort()
                            path = emptyList()
                        }
                    },
                    onDragCancel = {
                        current = null
                        path = emptyList()
                    }
                )
            }
    ) {
        val points = gridPoints(IntSize(size.width.toInt(), size.height.toInt()))
        val stroke = 4.dp.toPx()

        for (i in 1 until path.size) {
            drawLine(
                color = normalColor,
                start = points[path[i - 1]],
                end = points[path[i]],
                strokeWidth = stroke
            )
        }
        current?.let { pointer ->
            path.lastOrNull()?.let { last ->
                drawLine(color = normalColor, start = points[last], end = pointer, strokeWidth = stroke)
            }
        }

        points.forEachIndexed { index, center ->
            val selected = index in path
            drawCircle(
                color = normalColor,
                radius = 17.dp.toPx(),
                center = center,
                style = Stroke(width = 3.dp.toPx())
            )
            if (selected) {
                drawCircle(color = fillColor, radius = 7.dp.toPx(), center = center)
            }
        }
    }
}

private fun gridPoints(size: IntSize): List<Offset> {
    val cellW = size.width / 3f
    val cellH = size.height / 3f
    return (0..8).map { index ->
        Offset(
            x = cellW * ((index % 3) + 0.5f),
            y = cellH * ((index / 3) + 0.5f)
        )
    }
}

private fun hitTest(position: Offset, size: IntSize): Int? {
    val threshold = minOf(size.width, size.height) / 3f * 0.38f
    return gridPoints(size).indexOfFirst { point ->
        hypot(position.x - point.x, position.y - point.y) <= threshold
    }.takeIf { it >= 0 }
}
