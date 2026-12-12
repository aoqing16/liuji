package com.liuji.xiaoqi.ui.frame

import android.graphics.drawable.Drawable
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liuji.xiaoqi.data.AppUsageItem
import com.liuji.xiaoqi.data.CategoryWithApps
import com.liuji.xiaoqi.data.frame.FrameSearchHit
import com.liuji.xiaoqi.ui.FrameSearchDateMode
import com.liuji.xiaoqi.ui.FrameSearchScope
import com.liuji.xiaoqi.ui.components.AppUsageGrid
import com.liuji.xiaoqi.ui.theme.Accent
import com.liuji.xiaoqi.ui.theme.AccentSoft
import com.liuji.xiaoqi.ui.theme.CardBackground
import com.liuji.xiaoqi.ui.theme.PageBackground
import com.liuji.xiaoqi.ui.theme.Space
import com.liuji.xiaoqi.ui.theme.TextMuted
import com.liuji.xiaoqi.ui.theme.TextStrong

/** 画面记录顶部「最近使用」伪分类 id（非用户真实分类）。 */
internal const val FRAME_BROWSE_RECENT_ID = "__recent__"

private const val FRAME_BROWSE_APP_LIMIT = 8

data class FrameBrowseCategory(
    val categoryId: String,
    val categoryName: String,
    val categoryColor: Color,
    val apps: List<AppUsageItem>,
    val totalFrameCount: Long,
)

@Composable
fun FrameBrowseScreen(
    loading: Boolean,
    categories: List<FrameBrowseCategory>,
    searchQuery: String,
    searchMulti: Boolean,
    searchKeywords: List<String>,
    searchMatchAll: Boolean,
    searchScope: FrameSearchScope,
    searchPackages: Set<String>,
    searchCategories: List<CategoryWithApps>,
    searchCategoriesLoading: Boolean,
    searchStrict: Boolean,
    searchHits: List<FrameSearchHit>,
    searchHitIndex: Int,
    searchLoading: Boolean,
    searchLoadingMore: Boolean,
    searchHasMore: Boolean,
    searchTotal: Int?,
    searchMessage: String?,
    indexProgress: String?,
    searchSortDescending: Boolean = true,
    searchDateMode: FrameSearchDateMode = FrameSearchDateMode.ALL,
    searchSingleEpochDay: Long = 0L,
    searchRangeStartEpochDay: Long = 0L,
    searchRangeEndEpochDay: Long = 0L,
    onOpenSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchMultiChange: (Boolean) -> Unit,
    onSearchKeywordChange: (Int, String) -> Unit,
    onAddSearchKeyword: () -> Unit,
    onRemoveSearchKeyword: (Int) -> Unit,
    onSearchMatchAllChange: (Boolean) -> Unit,
    onSearchScopeChange: (FrameSearchScope) -> Unit,
    onPickSearchSinglePackage: (String) -> Unit,
    onPickSearchPackages: (Set<String>) -> Unit,
    onLoadSearchCategories: () -> Unit,
    onSearchStrictChange: (Boolean) -> Unit,
    onRunSearch: () -> Unit,
    onToggleSort: () -> Unit,
    onJumpToHit: (Int) -> Unit,
    onLoadMoreNearEnd: () -> Unit,
    onSearchDateModeChange: (FrameSearchDateMode) -> Unit,
    onSearchSingleDayChange: (Long) -> Unit,
    onSearchDateRangeChange: (Long, Long) -> Unit,
    onAppClick: (AppUsageItem) -> Unit,
    onReorderCategories: (List<String>) -> Unit,
    onOpenSettings: () -> Unit,
    iconLoader: (String) -> Drawable?,
) {
    var showSearchDialog by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }
    var appPickerSingle by remember { mutableStateOf(false) }
    val recentCategory = remember(categories) {
        categories.firstOrNull { it.categoryId == FRAME_BROWSE_RECENT_ID }
    }
    var reorderableOrder by remember {
        mutableStateOf(categories.filter { it.categoryId != FRAME_BROWSE_RECENT_ID })
    }
    LaunchedEffect(categories) {
        reorderableOrder = categories.filter { it.categoryId != FRAME_BROWSE_RECENT_ID }
    }
    val singleSearchLabel = remember(searchScope, searchPackages, searchCategories) {
        if (searchScope != FrameSearchScope.CURRENT) {
            null
        } else {
            val pkg = searchPackages.firstOrNull() ?: return@remember null
            searchCategories.asSequence()
                .flatMap { it.apps.asSequence() }
                .firstOrNull { it.packageName == pkg }
                ?.label
                ?: pkg
        }
    }

    if (showSearchDialog) {
        FrameSearchDialog(
            query = searchQuery,
            multi = searchMulti,
            keywords = searchKeywords,
            matchAll = searchMatchAll,
            searchScope = searchScope,
            singlePackageLabel = singleSearchLabel,
            pickedCount = if (searchScope == FrameSearchScope.PICKED) searchPackages.size else 0,
            strict = searchStrict,
            hits = searchHits,
            hitIndex = searchHitIndex,
            loading = searchLoading,
            loadingMore = searchLoadingMore,
            hasMore = searchHasMore,
            total = searchTotal,
            message = searchMessage,
            indexProgress = indexProgress,
            sortDescending = searchSortDescending,
            dateMode = searchDateMode,
            singleEpochDay = searchSingleEpochDay,
            rangeStartEpochDay = searchRangeStartEpochDay,
            rangeEndEpochDay = searchRangeEndEpochDay,
            onQueryChange = onSearchQueryChange,
            onMultiChange = onSearchMultiChange,
            onKeywordChange = onSearchKeywordChange,
            onAddKeyword = onAddSearchKeyword,
            onRemoveKeyword = onRemoveSearchKeyword,
            onMatchAllChange = onSearchMatchAllChange,
            onOpenSinglePicker = {
                onLoadSearchCategories()
                appPickerSingle = true
                showAppPicker = true
            },
            onScopeAll = { onSearchScopeChange(FrameSearchScope.ALL) },
            onOpenMultiPicker = {
                onLoadSearchCategories()
                appPickerSingle = false
                showAppPicker = true
            },
            onStrictChange = onSearchStrictChange,
            onDateModeChange = onSearchDateModeChange,
            onSingleDayChange = onSearchSingleDayChange,
            onDateRangeChange = onSearchDateRangeChange,
            onToggleSort = onToggleSort,
            onSearch = onRunSearch,
            onJump = { i ->
                onJumpToHit(i)
                showSearchDialog = false
            },
            onLoadMoreNearEnd = onLoadMoreNearEnd,
            onDismiss = { showSearchDialog = false },
        )
    }

    if (showAppPicker) {
        FrameAppScopePicker(
            categories = searchCategories,
            loading = searchCategoriesLoading,
            initialSelected = if (appPickerSingle) {
                searchPackages.take(1).toSet()
            } else {
                searchPackages
            },
            iconLoader = iconLoader,
            singleSelect = appPickerSingle,
            onDismiss = { showAppPicker = false },
            onConfirm = { packages ->
                if (appPickerSingle) {
                    packages.firstOrNull()?.let(onPickSearchSinglePackage)
                } else if (packages.isNotEmpty()) {
                    onPickSearchPackages(packages)
                }
                showAppPicker = false
            },
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(PageBackground)
            .statusBarsPadding(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Text(
                text = "画面记录",
                color = TextStrong,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = {
                onOpenSearch()
                showSearchDialog = true
            }) {
                Icon(Icons.Outlined.Search, contentDescription = "搜索画面", tint = Accent)
            }
        }

        when {
            loading && categories.isEmpty() -> {
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = Accent)
                    Spacer(Modifier.height(12.dp))
                    Text("加载有画面的应用…", color = TextMuted)
                }
            }
            categories.isEmpty() -> {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "还没有画面记录",
                        color = TextStrong,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "请到设置中开启「画面记录」与无障碍权限。",
                        color = TextMuted,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = onOpenSettings) {
                        Text("去设置", color = Accent)
                    }
                }
            }
            else -> {
                val listState = rememberLazyListState()
                val view = LocalView.current
                val pinnedCount = if (recentCategory != null) 1 else 0
                val canReorder = reorderableOrder.size > 1
                val dragDropState = rememberFrameBrowseDragDropState(
                    lazyListState = listState,
                    pinnedCount = pinnedCount,
                    onMove = { from, to ->
                        val fromOrd = from - pinnedCount
                        val toOrd = to - pinnedCount
                        if (fromOrd !in reorderableOrder.indices ||
                            toOrd !in reorderableOrder.indices
                        ) {
                            return@rememberFrameBrowseDragDropState
                        }
                        reorderableOrder = reorderableOrder.toMutableList().also { list ->
                            list.add(toOrd, list.removeAt(fromOrd))
                        }
                    },
                    onDragEnd = {
                        onReorderCategories(reorderableOrder.map { it.categoryId })
                    },
                    onDragActivated = {
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            view.performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
                        }
                    },
                )
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (canReorder) {
                                Modifier.frameBrowseDragContainer(dragDropState)
                            } else {
                                Modifier
                            },
                        ),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    if (recentCategory != null) {
                        item(key = FRAME_BROWSE_RECENT_ID, contentType = "recent") {
                            FrameBrowseCategorySection(
                                category = recentCategory,
                                iconLoader = iconLoader,
                                onAppClick = onAppClick,
                                isDragging = false,
                            )
                        }
                    }
                    itemsIndexed(
                        items = reorderableOrder,
                        key = { _, cat -> cat.categoryId },
                        contentType = { _, _ -> "category" },
                    ) { index, cat ->
                        val listIndex = index + pinnedCount
                        if (canReorder) {
                            FrameBrowseDraggableItem(
                                dragDropState = dragDropState,
                                index = listIndex,
                            ) { isDragging ->
                                FrameBrowseCategorySection(
                                    category = cat,
                                    iconLoader = iconLoader,
                                    onAppClick = onAppClick,
                                    isDragging = isDragging,
                                )
                            }
                        } else {
                            FrameBrowseCategorySection(
                                category = cat,
                                iconLoader = iconLoader,
                                onAppClick = onAppClick,
                                isDragging = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FrameBrowseCategorySection(
    category: FrameBrowseCategory,
    iconLoader: (String) -> Drawable?,
    onAppClick: (AppUsageItem) -> Unit,
    isDragging: Boolean,
) {
    val shape = RoundedCornerShape(16.dp)
    val elevation by animateDpAsState(
        targetValue = if (isDragging) 14.dp else 0.dp,
        label = "browse-drag-elevation",
    )
    val dim by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        label = "browse-drag-dim",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(elevation, shape, clip = false)
            .clip(shape)
            .background(
                if (isDragging) {
                    AccentSoft.copy(alpha = 0.55f)
                } else {
                    Color.Transparent
                },
            )
            .then(
                if (isDragging) {
                    Modifier.border(2.dp, Accent, shape)
                } else {
                    Modifier
                },
            )
            .graphicsLayer {
                alpha = 1f - dim * 0.02f
            }
            .padding(if (isDragging) 8.dp else 0.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(
                Modifier
                    .size(12.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(category.categoryColor),
            )
            Spacer(Modifier.size(8.dp))
            Text(
                text = category.categoryName,
                color = TextStrong,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (isDragging) {
                Text(
                    text = "拖动排序中",
                    color = Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.size(6.dp))
        Text(
            text = if (category.categoryId == FRAME_BROWSE_RECENT_ID) {
                "最近画面 · ${category.apps.size} 个应用"
            } else {
                "近 7 天 ${category.totalFrameCount} 帧 · ${category.apps.size} 个应用"
            },
            color = TextMuted,
            fontSize = 13.sp,
        )
        Spacer(Modifier.size(10.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBackground)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            AppUsageGrid(
                apps = category.apps,
                iconLoader = iconLoader,
                defaultLimit = FRAME_BROWSE_APP_LIMIT,
                onAppClick = onAppClick,
                valueText = { "${it.millis} 帧" },
            )
        }
    }
}
