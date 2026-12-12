package com.liuji.xiaoqi.ui.frame

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

/** 手指位移 → 卡片位移的比例。 */
private const val DragDeltaScale = 0.78f

/** 靠近边缘多少 px 才开始自动滚。 */
private const val EdgeScrollZonePx = 140f

/** 单帧自动滚上限（像素）。 */
private const val EdgeScrollMaxPx = 16f

/**
 * LazyColumn 长按拖拽排序（改编自 Compose foundation demo）。
 * [pinnedCount] 顶部固定不可拖的条数（如「最近使用」）。
 */
@Composable
internal fun rememberFrameBrowseDragDropState(
    lazyListState: LazyListState,
    pinnedCount: Int = 0,
    onMove: (fromIndex: Int, toIndex: Int) -> Unit,
    onDragEnd: () -> Unit = {},
    onDragActivated: () -> Unit = {},
): FrameBrowseDragDropState {
    val scope = rememberCoroutineScope()
    val state = remember(lazyListState, pinnedCount) {
        FrameBrowseDragDropState(
            state = lazyListState,
            pinnedCount = pinnedCount,
            onMove = onMove,
            onDragEnd = onDragEnd,
            onDragActivated = onDragActivated,
            scope = scope,
        )
    }
    state.onMove = onMove
    state.onDragEnd = onDragEnd
    state.onDragActivated = onDragActivated
    LaunchedEffect(state) {
        while (true) {
            val diff = state.scrollChannel.receive()
            lazyListState.scrollBy(diff)
        }
    }
    return state
}

internal class FrameBrowseDragDropState(
    private val state: LazyListState,
    private val pinnedCount: Int,
    var onMove: (Int, Int) -> Unit,
    var onDragEnd: () -> Unit,
    var onDragActivated: () -> Unit,
    private val scope: CoroutineScope,
) {
    var draggingItemIndex by mutableStateOf<Int?>(null)
        private set

    internal val scrollChannel = Channel<Float>(Channel.UNLIMITED)

    private var draggingItemDraggedDelta by mutableFloatStateOf(0f)
    private var draggingItemInitialOffset by mutableIntStateOf(0)

    internal val draggingItemOffset: Float
        get() = draggingItemLayoutInfo?.let { item ->
            draggingItemInitialOffset + draggingItemDraggedDelta - item.offset
        } ?: 0f

    private val draggingItemLayoutInfo: LazyListItemInfo?
        get() = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == draggingItemIndex }

    internal var previousIndexOfDraggedItem by mutableStateOf<Int?>(null)
        private set

    internal var previousItemOffset = Animatable(0f)
        private set

    internal fun onDragStart(offset: Offset) {
        val hit = state.layoutInfo.visibleItemsInfo.firstOrNull { item ->
            offset.y.toInt() in item.offset..(item.offset + item.size)
        } ?: return
        if (hit.index < pinnedCount) return
        draggingItemIndex = hit.index
        draggingItemInitialOffset = hit.offset
        draggingItemDraggedDelta = 0f
        onDragActivated()
    }

    internal fun onDragInterrupted() {
        val wasDragging = draggingItemIndex != null
        if (wasDragging) {
            previousIndexOfDraggedItem = draggingItemIndex
            val startOffset = draggingItemOffset
            scope.launch {
                previousItemOffset.snapTo(startOffset)
                previousItemOffset.animateTo(
                    0f,
                    spring(
                        stiffness = Spring.StiffnessMediumLow,
                        visibilityThreshold = 1f,
                    ),
                )
                previousIndexOfDraggedItem = null
            }
        }
        draggingItemDraggedDelta = 0f
        draggingItemIndex = null
        draggingItemInitialOffset = 0
        if (wasDragging) onDragEnd()
    }

    internal fun onDrag(offset: Offset) {
        draggingItemDraggedDelta += offset.y * DragDeltaScale
        val draggingItem = draggingItemLayoutInfo ?: return
        val startOffset = draggingItem.offset + draggingItemOffset
        val endOffset = startOffset + draggingItem.size
        val middleOffset = startOffset + (endOffset - startOffset) / 2f

        // 越过目标约 40% 处即换位（比正中心更跟手，仍避免轻抖跳格）
        val targetItem = state.layoutInfo.visibleItemsInfo.find { item ->
            if (item.index < pinnedCount || item.index == draggingItem.index) return@find false
            val movingDown = item.index > draggingItem.index
            val threshold = item.offset + item.size * if (movingDown) 0.4f else 0.6f
            if (movingDown) {
                middleOffset > threshold
            } else {
                middleOffset < threshold
            }
        }
        if (targetItem != null) {
            if (
                draggingItem.index == state.firstVisibleItemIndex ||
                targetItem.index == state.firstVisibleItemIndex
            ) {
                state.requestScrollToItem(
                    state.firstVisibleItemIndex,
                    state.firstVisibleItemScrollOffset,
                )
            }
            onMove(draggingItem.index, targetItem.index)
            draggingItemIndex = targetItem.index
        } else {
            val viewportStart = state.layoutInfo.viewportStartOffset.toFloat()
            val viewportEnd = state.layoutInfo.viewportEndOffset.toFloat()
            val overscroll = when {
                draggingItemDraggedDelta > 0f -> {
                    val overflow = endOffset - (viewportEnd - EdgeScrollZonePx)
                    if (overflow <= 0f) {
                        0f
                    } else {
                        val t = (overflow / EdgeScrollZonePx).coerceIn(0f, 1f)
                        t * t * EdgeScrollMaxPx
                    }
                }
                draggingItemDraggedDelta < 0f -> {
                    val overflow = (viewportStart + EdgeScrollZonePx) - startOffset
                    if (overflow <= 0f) {
                        0f
                    } else {
                        val t = (overflow / EdgeScrollZonePx).coerceIn(0f, 1f)
                        -t * t * EdgeScrollMaxPx
                    }
                }
                else -> 0f
            }
            if (overscroll.absoluteValue > 0.5f) {
                scrollChannel.trySend(overscroll)
            }
        }
    }

    private val LazyListItemInfo.offsetEnd: Int
        get() = offset + size
}

internal fun Modifier.frameBrowseDragContainer(
    dragDropState: FrameBrowseDragDropState,
): Modifier = pointerInput(dragDropState) {
    detectDragGesturesAfterLongPress(
        onDrag = { change, dragAmount ->
            change.consume()
            dragDropState.onDrag(dragAmount)
        },
        onDragStart = { offset -> dragDropState.onDragStart(offset) },
        onDragEnd = { dragDropState.onDragInterrupted() },
        onDragCancel = { dragDropState.onDragInterrupted() },
    )
}

@Composable
internal fun LazyItemScope.FrameBrowseDraggableItem(
    dragDropState: FrameBrowseDragDropState,
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(isDragging: Boolean) -> Unit,
) {
    val dragging = index == dragDropState.draggingItemIndex
    val draggingModifier = when {
        dragging -> {
            Modifier
                .zIndex(1f)
                .graphicsLayer {
                    translationY = dragDropState.draggingItemOffset
                    scaleX = 1.03f
                    scaleY = 1.03f
                    shadowElevation = 24f
                }
        }
        index == dragDropState.previousIndexOfDraggedItem -> {
            Modifier
                .zIndex(1f)
                .graphicsLayer {
                    translationY = dragDropState.previousItemOffset.value
                }
        }
        else -> Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
    }
    Column(modifier = modifier.then(draggingModifier)) {
        content(dragging)
    }
}
