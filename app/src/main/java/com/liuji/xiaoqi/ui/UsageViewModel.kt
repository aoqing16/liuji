package com.liuji.xiaoqi.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.liuji.xiaoqi.data.AppCategoryAssignment
import com.liuji.xiaoqi.data.AppUsageItem
import com.liuji.xiaoqi.data.Categories
import com.liuji.xiaoqi.data.CategoryUsageItem
import com.liuji.xiaoqi.data.CategoryWithApps
import com.liuji.xiaoqi.data.HindsightAppDetail
import com.liuji.xiaoqi.data.PeriodSummary
import com.liuji.xiaoqi.data.StatsPeriod
import com.liuji.xiaoqi.data.UsageRepository
import com.liuji.xiaoqi.data.UserCategoryWithCount
import com.liuji.xiaoqi.data.db.PrivacyAppEntity
import com.liuji.xiaoqi.data.export.UsageExportWriter
import com.liuji.xiaoqi.data.frame.FrameFtsProgress
import com.liuji.xiaoqi.data.frame.FrameInterval
import com.liuji.xiaoqi.data.frame.FrameSearchCursor
import com.liuji.xiaoqi.data.frame.FrameSearchHit
import com.liuji.xiaoqi.data.frame.TimelineItem
import com.liuji.xiaoqi.data.frame.UiFrameSnapshot
import com.liuji.xiaoqi.ui.frame.FRAME_BROWSE_RECENT_ID
import com.liuji.xiaoqi.ui.frame.FrameBrowseCategory
import com.liuji.xiaoqi.frame.AccessibilityWatchdog
import com.liuji.xiaoqi.frame.FrameBlacklistItem
import com.liuji.xiaoqi.frame.FrameBlacklistStore
import com.liuji.xiaoqi.frame.FrameCaptureAccessibilityService
import com.liuji.xiaoqi.frame.FrameRecorderService
import com.liuji.xiaoqi.hindsight.HindsightAggregator
import com.liuji.xiaoqi.hindsight.HindsightIconStore
import com.liuji.xiaoqi.hindsight.HindsightSync
import com.liuji.xiaoqi.hindsight.WebDavAccount
import com.liuji.xiaoqi.hindsight.db.HindsightDatabase
import com.liuji.xiaoqi.ui.theme.Accent
import com.liuji.xiaoqi.ui.theme.ThemeMode
import com.liuji.xiaoqi.ui.theme.ThemePrefs
import com.liuji.xiaoqi.ima.ImaSyncPrefs
import com.liuji.xiaoqi.ima.ImaSyncRepository
import com.liuji.xiaoqi.log.AppLog
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class FrameSearchScope {
    CURRENT,
    PICKED,
    ALL,
}

enum class FrameSearchDateMode {
    ALL,
    SINGLE,
    RANGE,
}

enum class AppScreen {
    DASHBOARD,
    SETTINGS,
    RUNTIME_LOG,
    FRAME_VIEWER,
    HINDSIGHT_APP_DETAIL,
    CATEGORY_USAGE_DETAIL,
}

data class CategoryUsageDetailState(
    val categoryId: String,
    val categoryName: String,
    val categoryColor: androidx.compose.ui.graphics.Color,
    val totalMillis: Long,
    val apps: List<AppUsageItem>,
)

sealed interface CategoryEditorMode {
    data object Create : CategoryEditorMode
    data class Edit(val category: UserCategoryWithCount) : CategoryEditorMode
}

data class CategoriesUiState(
    val loading: Boolean = true,
    val categoriesWithApps: List<CategoryWithApps> = emptyList(),
    val allApps: List<AppCategoryAssignment> = emptyList(),
    val addAppSearchQuery: String = "",
    val editor: CategoryEditorMode? = null,
    val deleteTarget: UserCategoryWithCount? = null,
    val addAppTarget: UserCategoryWithCount? = null,
    /** 分类页 LazyColumn 滚动位置 */
    val listFirstVisibleIndex: Int = 0,
    val listFirstVisibleOffset: Int = 0,
    /** 新建后滚到该分类；UI 消费后清空 */
    val scrollToCategoryId: String? = null,
)

enum class DayViewMode {
    CHART,
    TIMELINE,
}

/** 时间戳视图颗粒度：时/分堆叠同档 App，秒为进入→离开会话 */
enum class TimelineGranularity {
    HOUR,
    MINUTE,
    SECOND,
}

/** 从堆叠时段钻入后的一级：以该粒度展示 [rangeStart, rangeEnd) */
data class TimelineDrillLevel(
    val granularity: TimelineGranularity,
    val rangeStart: Long,
    val rangeEnd: Long,
)

/** 看板数据来源：本机 UsageStats / 电脑 Hindsight 云端只读缓存 */
enum class DataSource {
    PHONE,
    HINDSIGHT_CLOUD,
}

/** 冷启动无障碍引导弹窗类型 */
enum class AccessibilityPromptKind {
    NONE,
    /** 名单未开：引导首次开启 */
    NEED_ENABLE,
    /** 名单开着但未绑定：引导关开一次 */
    STALE,
}

data class UsageUiState(
    val hasPermission: Boolean = false,
    /** 已完成至少一次使用情况权限探测；未完成前不要画「去开启权限」页，否则会闪一下 */
    val permissionResolved: Boolean = false,
    val screen: AppScreen = AppScreen.DASHBOARD,
    val dataSource: DataSource = DataSource.PHONE,
    val period: StatsPeriod = StatsPeriod.DAY,
    val offset: Int = 0,
    val dayViewMode: DayViewMode = DayViewMode.CHART,
    val timelineGranularity: TimelineGranularity = TimelineGranularity.SECOND,
    val timelineDrillStack: List<TimelineDrillLevel> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val cloudSyncing: Boolean = false,
    val exporting: Boolean = false,
    val showExportDialog: Boolean = false,
    val summary: PeriodSummary? = null,
    val timeline: List<TimelineItem> = emptyList(),
    val timelineLoading: Boolean = false,
    val selectedHour: Int? = null,
    val error: String? = null,
    val message: String? = null,
    // settings
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val frameRecordingEnabled: Boolean = false,
    val frameInterval: FrameInterval = FrameInterval.S30,
    /** 无障碍真正可用（已绑定 / 本进程已连接） */
    val accessibilityEnabled: Boolean = false,
    /** Secure 名单仍开着但未真正绑定（经延迟确认，避免冷启动误报） */
    val accessibilityStale: Boolean = false,
    /** 冷启动无障碍引导弹窗；用户取消后本进程内不再弹，恢复正常后再失效会重新弹 */
    val accessibilityPrompt: AccessibilityPromptKind = AccessibilityPromptKind.NONE,
    val accessibilityPromptDismissed: Boolean = false,
    /** 系统仍挂着升级前的旧无障碍组件，需引导改开「留迹画面记录」 */
    val accessibilityLegacyListed: Boolean = false,
    val frameCount: Long = 0,
    val frameBlacklist: List<FrameBlacklistItem> = emptyList(),
    val frameBlacklistPending: List<FrameBlacklistItem> = emptyList(),
    val frameBlacklistPickerOpen: Boolean = false,
    val frameBlacklistSearch: String = "",
    val frameBlacklistCandidates: List<AppCategoryAssignment> = emptyList(),
    val privacyApps: List<PrivacyAppEntity> = emptyList(),
    val privacyAppPickerOpen: Boolean = false,
    val privacyAppSearch: String = "",
    val privacyAppCandidates: List<AppCategoryAssignment> = emptyList(),
    val webDavAccount: WebDavAccount = WebDavAccount(),
    val hindsightLastSync: String? = null,
    val hindsightConfigured: Boolean = false,
    val hindsightDeviceLabel: String = "Windows",
    /** 图标预加载完成后递增，驱动 Compose 刷新 */
    val hindsightIconEpoch: Int = 0,
    // frame viewer
    val frameAppPackage: String? = null,
    val frameAppLabel: String = "",
    val frames: List<UiFrameSnapshot> = emptyList(),
    val frameIndex: Int = 0,
    val framesLoading: Boolean = false,
    val frameSearchQuery: String = "",
    val frameSearchMulti: Boolean = false,
    val frameSearchKeywords: List<String> = listOf(""),
    /** true=每个关键词都要出现；false=任一关键词即可 */
    val frameSearchMatchAll: Boolean = false,
    val frameSearchScope: FrameSearchScope = FrameSearchScope.CURRENT,
    val frameSearchPackages: Set<String> = emptySet(),
    val frameSearchCategories: List<CategoryWithApps> = emptyList(),
    val frameSearchCategoriesLoading: Boolean = false,
    val frameSearchStrict: Boolean = false,
    val frameSearchHits: List<FrameSearchHit> = emptyList(),
    val frameSearchHitIndex: Int = 0,
    val frameSearchLoading: Boolean = false,
    val frameSearchLoadingMore: Boolean = false,
    /** null=尚未算出或正在计算 */
    val frameSearchTotal: Int? = null,
    val frameSearchHasMore: Boolean = false,
    val frameSearchMessage: String? = null,
    val frameSearchDateMode: FrameSearchDateMode = FrameSearchDateMode.ALL,
    val frameSearchSingleEpochDay: Long = 0L,
    val frameSearchRangeStartEpochDay: Long = 0L,
    val frameSearchRangeEndEpochDay: Long = 0L,
    /** true=时间降序（新→旧），false=升序 */
    val frameSearchSortDescending: Boolean = true,
    val frameFtsProgress: FrameFtsProgress = FrameFtsProgress(),
    // hindsight app detail
    val hindsightAppDetail: HindsightAppDetail? = null,
    val hindsightAppDetailLoading: Boolean = false,
    val categoriesUi: CategoriesUiState = CategoriesUiState(),
    val phoneBottomTab: PhoneBottomTab = PhoneBottomTab.DASHBOARD,
    val frameBrowseCategories: List<FrameBrowseCategory> = emptyList(),
    val frameBrowseLoading: Boolean = false,
    val categoryUsageDetail: CategoryUsageDetailState? = null,
    /** 看板 LazyColumn 滚动位置（二级页返回后恢复） */
    val dashboardFirstVisibleIndex: Int = 0,
    val dashboardFirstVisibleOffset: Int = 0,
    val hindsightListFirstVisibleIndex: Int = 0,
    val hindsightListFirstVisibleOffset: Int = 0,
    /** 首页/电脑看板按应用名或包名过滤 */
    val dashboardAppQuery: String = "",
)

val UsageUiState.effectiveTimelineGranularity: TimelineGranularity
    get() = timelineDrillStack.lastOrNull()?.granularity ?: timelineGranularity

sealed interface ExportEvent {
    data class Share(val intent: Intent) : ExportEvent
}

class UsageViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = UsageRepository(application)
    private val hindsightSync = HindsightSync(application)
    private val hindsightAggregator = HindsightAggregator(application)
    private val hindsightIcons = HindsightIconStore(application)

    private val _state = MutableStateFlow(
        UsageUiState(
            themeMode = ThemePrefs.read(application),
            // 同步探测，避免首帧 hasPermission=false 画出权限页再切走造成闪屏
            hasPermission = repository.hasUsageAccess(),
            permissionResolved = true,
        ),
    )
    val state: StateFlow<UsageUiState> = _state.asStateFlow()

    private val _exportEvents = MutableSharedFlow<ExportEvent>(extraBufferCapacity = 1)
    val exportEvents: SharedFlow<ExportEvent> = _exportEvents.asSharedFlow()

    private var loadJob: Job? = null
    private var timelineJob: Job? = null
    private var exportJob: Job? = null
    private var cloudJob: Job? = null
    private var settingsJob: Job? = null
    /** 当前 timeline 对应的日 offset；避免重复加载 */
    private var timelineLoadedOffset: Int? = null
    /** 最近一次看板成功加载的本地日 / 时刻，供回前台判断是否过期 */
    private var lastLoadedLocalDate: java.time.LocalDate? = null
    private var lastLoadedAt: Long = 0L
    private var frameSearchAnchor: FrameSearchAnchor? = null
    private var frameSearchJob: Job? = null
    private var frameSearchCountJob: Job? = null
    private var frameSearchCursor: FrameSearchCursor? = null
    private var frameSearchParams: FrameSearchParams? = null
    /** 冷启动时名单已开、服务尚未绑上会短暂像 stale；延迟确认后再提示 */
    private var accessibilityStaleConfirmJob: Job? = null

    init {
        // refreshPermissionAndData() 内部已调用 loadSettings()，避免启动期双倍 Room IO
        refreshPermissionAndData()
        AccessibilityWatchdog.onServiceConnectedListener = {
            applyAccessibilitySnapshot(getApplication(), notifyIfStale = false)
        }
        viewModelScope.launch {
            repository.frameFtsProgress().collect { progress ->
                _state.update { it.copy(frameFtsProgress = progress) }
            }
        }
    }

    override fun onCleared() {
        if (AccessibilityWatchdog.onServiceConnectedListener != null) {
            AccessibilityWatchdog.onServiceConnectedListener = null
        }
        super.onCleared()
    }

    fun refreshPermissionAndData() {
        val granted = repository.hasUsageAccess()
        val app = getApplication<Application>()
        _state.update {
            it.copy(
                hasPermission = granted,
                permissionResolved = true,
            )
        }
        applyAccessibilitySnapshot(app, notifyIfStale = true)
        loadSettings()
        if (_state.value.dataSource == DataSource.HINDSIGHT_CLOUD) {
            reload()
        } else if (granted) {
            reload()
        } else {
            _state.update { it.copy(loading = false, summary = null) }
        }
    }

    /**
     * 无障碍状态唯一入口。
     * - 未配置（名单没有）：冷启动弹 NEED_ENABLE
     * - 假开着（名单有但未连接）：延迟确认后弹 STALE
     * - 用户点取消后本进程内不再弹；服务真正连上后清状态
     */
    private fun applyAccessibilitySnapshot(app: Application, notifyIfStale: Boolean = false) {
        val snap = AccessibilityWatchdog.snapshot(app)
        val connected = FrameCaptureAccessibilityService.isServiceConnected()
        val ok = connected || snap.operational

        if (ok) {
            accessibilityStaleConfirmJob?.cancel()
            accessibilityStaleConfirmJob = null
            val hadPrompt = _state.value.accessibilityPrompt != AccessibilityPromptKind.NONE ||
                _state.value.accessibilityStale
            _state.update {
                it.copy(
                    accessibilityEnabled = true,
                    accessibilityStale = false,
                    accessibilityPrompt = AccessibilityPromptKind.NONE,
                    accessibilityPromptDismissed = false,
                    accessibilityLegacyListed = snap.legacyListed,
                )
            }
            if (hadPrompt || connected) {
                AccessibilityWatchdog.clearStaleNotification(app)
            }
            return
        }

        _state.update {
            it.copy(
                accessibilityEnabled = false,
                accessibilityLegacyListed = snap.legacyListed,
            )
        }

        // 名单都没有 → 未配置，可立刻引导（Secure 名单可靠，无需防抖）
        if (!snap.listed) {
            accessibilityStaleConfirmJob?.cancel()
            accessibilityStaleConfirmJob = null
            offerAccessibilityPrompt(AccessibilityPromptKind.NEED_ENABLE)
            return
        }

        // 名单有、未连上：可能冷启动尚未 bind，延迟确认
        if (_state.value.accessibilityStale ||
            _state.value.accessibilityPrompt == AccessibilityPromptKind.STALE
        ) {
            if (notifyIfStale && !_state.value.accessibilityPromptDismissed) {
                AccessibilityWatchdog.checkAndNotify(app, forceNotify = false)
            }
            return
        }
        if (accessibilityStaleConfirmJob?.isActive == true) return
        val shouldNotify = notifyIfStale
        accessibilityStaleConfirmJob = viewModelScope.launch {
            delay(STALE_CONFIRM_DELAY_MS)
            val again = AccessibilityWatchdog.snapshot(app)
            val againConnected = FrameCaptureAccessibilityService.isServiceConnected()
            if (againConnected || again.operational) {
                _state.update {
                    it.copy(
                        accessibilityEnabled = true,
                        accessibilityStale = false,
                        accessibilityPrompt = AccessibilityPromptKind.NONE,
                        accessibilityPromptDismissed = false,
                        accessibilityLegacyListed = again.legacyListed,
                    )
                }
                AccessibilityWatchdog.clearStaleNotification(app)
                return@launch
            }
            if (!again.listed) {
                offerAccessibilityPrompt(AccessibilityPromptKind.NEED_ENABLE)
                return@launch
            }
            _state.update {
                it.copy(
                    accessibilityEnabled = false,
                    accessibilityStale = true,
                    accessibilityLegacyListed = again.legacyListed,
                )
            }
            offerAccessibilityPrompt(AccessibilityPromptKind.STALE)
            if (shouldNotify && !_state.value.accessibilityPromptDismissed) {
                AccessibilityWatchdog.checkAndNotify(app, forceNotify = false)
            }
        }
    }

    private fun offerAccessibilityPrompt(kind: AccessibilityPromptKind) {
        if (kind == AccessibilityPromptKind.NONE) return
        _state.update { s ->
            // 已点过取消：只更新 kind（设置页文案），不再强弹
            s.copy(accessibilityPrompt = kind)
        }
    }

    fun dismissAccessibilityPrompt() {
        _state.update { it.copy(accessibilityPromptDismissed = true) }
    }

    /** 去系统无障碍授权；不标记取消，返回后若仍未开启弹窗可继续留着 */
    fun openAccessibilitySettingsFromPrompt(): Intent = openAccessibilitySettings()

    fun setDataSource(source: DataSource) {
        if (_state.value.dataSource == source) return
        timelineLoadedOffset = null
        _state.update {
            it.copy(
                dataSource = source,
                screen = AppScreen.DASHBOARD,
                selectedHour = null,
                dayViewMode = DayViewMode.CHART,
                timeline = emptyList(),
                timelineDrillStack = emptyList(),
                summary = null,
                loading = true,
                hindsightAppDetail = null,
                hindsightAppDetailLoading = false,
            )
        }
        if (source == DataSource.HINDSIGHT_CLOUD) {
            val account = hindsightSync.account()
            if (!account.configured) {
                _state.update {
                    it.copy(
                        loading = false,
                        message = "请先在设置中填写云盘账号与应用密码",
                    )
                }
                openSettings()
                return
            }
            viewModelScope.launch {
                val hasCache = withContext(Dispatchers.IO) { hindsightSync.hasCachedData() }
                if (!hasCache) {
                    syncHindsightCloud()
                } else {
                    reload()
                }
            }
            return
        }
        reload()
    }

    /** 下拉刷新：本机重拉 UsageStats；电脑模式只读拉取 WebDAV */
    fun forceRefresh() {
        if (_state.value.refreshing || _state.value.cloudSyncing) return
        when (_state.value.dataSource) {
            DataSource.HINDSIGHT_CLOUD -> syncHindsightCloud()
            DataSource.PHONE -> {
                if (!_state.value.hasPermission) return
                timelineLoadedOffset = null
                loadJob?.cancel()
                loadJob = viewModelScope.launch {
                    _state.update { it.copy(refreshing = true, error = null, message = null) }
                    val period = _state.value.period
                    val offset = _state.value.offset
                    runCatching {
                        withContext(Dispatchers.IO) {
                            repository.loadSummary(period, offset)
                        }
                    }.onSuccess { summary ->
                        markLoaded()
                        _state.update {
                            it.copy(
                                loading = false,
                                refreshing = false,
                                summary = summary,
                                error = null,
                                message = "已更新使用记录",
                            )
                        }
                        if (period == StatsPeriod.DAY) {
                            loadTimeline(sync = true)
                        }
                    }.onFailure { e ->
                        _state.update {
                            it.copy(
                                loading = false,
                                refreshing = false,
                                error = e.message ?: "刷新失败",
                            )
                        }
                    }
                }
            }
        }
    }

    fun syncHindsightCloud() {
        if (_state.value.cloudSyncing) return
        cloudJob?.cancel()
        cloudJob = viewModelScope.launch {
            _state.update {
                it.copy(cloudSyncing = true, refreshing = true, error = null, message = null)
            }
            runCatching {
                withContext(Dispatchers.IO) { hindsightSync.pullReadOnly(lookbackDays = 60) }
            }.onSuccess { result ->
                hindsightIcons.clearMemory()
                com.liuji.xiaoqi.ui.components.IconBitmapCache.clear()
                _state.update {
                    it.copy(
                        cloudSyncing = false,
                        refreshing = false,
                        message = result.message,
                        hindsightLastSync = java.time.Instant.now().toString(),
                        hindsightIconEpoch = it.hindsightIconEpoch + 1,
                    )
                }
                if (_state.value.dataSource == DataSource.HINDSIGHT_CLOUD) {
                    reload()
                }
                loadSettings()
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        cloudSyncing = false,
                        refreshing = false,
                        error = e.message ?: "云端同步失败",
                    )
                }
            }
        }
    }

    fun saveWebDavAccount(url: String, user: String, password: String, rootPath: String) {
        val existing = hindsightSync.account()
        val next = WebDavAccount(
            url = url.ifBlank { WebDavAccount.DEFAULT_URL },
            user = user.trim(),
            password = password.ifBlank { existing.password },
            rootPath = rootPath.ifBlank { WebDavAccount.DEFAULT_ROOT },
        )
        hindsightSync.saveAccount(next)
        _state.update {
            it.copy(
                webDavAccount = next.copy(password = ""),
                hindsightConfigured = next.configured,
                message = "已保存云盘账号（只读拉取，不会写入云盘）",
            )
        }
        loadSettings()
    }

    /** Activity onResume：权限必刷；本机今日数据过期或跨日则静默重载；AI对话补传已完成日 */
    fun onAppResume() {
        val granted = repository.hasUsageAccess()
        val app = getApplication<Application>()
        _state.update {
            it.copy(
                hasPermission = granted,
                permissionResolved = true,
            )
        }
        applyAccessibilitySnapshot(app, notifyIfStale = true)
        val s = _state.value
        when (s.dataSource) {
            DataSource.PHONE -> {
                if (granted && shouldReloadOnResume(s)) reload()
            }
            DataSource.HINDSIGHT_CLOUD -> {
                if (s.summary == null) reload()
            }
        }
        loadSettings()
        maybeCatchUpAiSync()
    }

    /** 自动同步开启时，打开 App 补传未上传的已完成日（防 WorkManager 不准点） */
    private fun maybeCatchUpAiSync() {
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = ImaSyncPrefs(getApplication())
            val cfg = prefs.loadConfig()
            if (!cfg.autoEnabled || !prefs.isConfigured()) return@launch
            runCatching {
                ImaSyncRepository(getApplication()).syncIncremental(forceOverwrite = false)
            }.onFailure { AppLog.w("ImaSync", "resume catch-up", it) }
        }
    }

    private fun shouldReloadOnResume(s: UsageUiState): Boolean {
        if (s.summary == null) return true
        if (s.offset != 0) return false
        val today = java.time.LocalDate.now()
        val dayChanged = lastLoadedLocalDate != null && lastLoadedLocalDate != today
        val stale = lastLoadedAt > 0L &&
            System.currentTimeMillis() - lastLoadedAt >= RESUME_REFRESH_STALE_MS
        return dayChanged || stale
    }

    /** @return true 表示已消费返回（不退出 App） */
    fun handleBack(): Boolean {
        val s = _state.value
        return when {
            s.showExportDialog -> {
                dismissExportDialog()
                true
            }
            s.screen == AppScreen.HINDSIGHT_APP_DETAIL -> {
                closeHindsightAppDetail()
                true
            }
            s.screen == AppScreen.CATEGORY_USAGE_DETAIL -> {
                closeCategoryUsageDetail()
                true
            }
            s.screen == AppScreen.DASHBOARD &&
                s.dayViewMode == DayViewMode.TIMELINE &&
                s.timelineDrillStack.isNotEmpty() -> {
                timelineDrillUp()
                true
            }
            s.screen == AppScreen.RUNTIME_LOG -> {
                openSettings()
                true
            }
            s.screen == AppScreen.FRAME_VIEWER -> {
                // 回到底栏内容；保留进入查看器前的 Tab（如画面记录）
                _state.update {
                    it.copy(
                        screen = AppScreen.DASHBOARD,
                        frames = emptyList(),
                        frameAppPackage = null,
                    )
                }
                true
            }
            s.screen == AppScreen.DASHBOARD &&
                s.phoneBottomTab == PhoneBottomTab.SETTINGS -> {
                selectPhoneBottomTab(PhoneBottomTab.DASHBOARD)
                true
            }
            s.dataSource == DataSource.HINDSIGHT_CLOUD && s.screen == AppScreen.DASHBOARD -> {
                setDataSource(DataSource.PHONE)
                true
            }
            else -> false
        }
    }

    fun openSettings() {
        selectPhoneBottomTab(PhoneBottomTab.SETTINGS)
    }

    fun openRuntimeLog() {
        _state.update { it.copy(screen = AppScreen.RUNTIME_LOG) }
    }

    fun selectPhoneBottomTab(tab: PhoneBottomTab) {
        _state.update {
            it.copy(
                phoneBottomTab = tab,
                screen = AppScreen.DASHBOARD,
                categoryUsageDetail = null,
                hindsightAppDetail = null,
                hindsightAppDetailLoading = false,
            )
        }
        when (tab) {
            PhoneBottomTab.CATEGORIES -> loadCategoriesData()
            PhoneBottomTab.FRAMES -> loadFrameBrowseData()
            PhoneBottomTab.SETTINGS -> loadSettings()
            PhoneBottomTab.DASHBOARD, PhoneBottomTab.CLOUD_SYNC -> Unit
        }
    }

    fun setAddAppSearch(query: String) {
        _state.update { it.copy(categoriesUi = it.categoriesUi.copy(addAppSearchQuery = query)) }
    }

    fun openCategoryUsageDetail(item: CategoryUsageItem) {
        val summary = _state.value.summary ?: return
        val hour = if (_state.value.period == StatsPeriod.DAY) _state.value.selectedHour else null
        val apps = summary.appsForHour(hour)
            .filter { it.categoryId == item.categoryId }
            .sortedByDescending { it.millis }
        _state.update {
            it.copy(
                screen = AppScreen.CATEGORY_USAGE_DETAIL,
                categoryUsageDetail = CategoryUsageDetailState(
                    categoryId = item.categoryId,
                    categoryName = item.name,
                    categoryColor = item.color,
                    totalMillis = item.millis,
                    apps = apps,
                ),
            )
        }
    }

    fun closeCategoryUsageDetail() {
        _state.update {
            it.copy(screen = AppScreen.DASHBOARD, categoryUsageDetail = null)
        }
    }

    fun openCreateCategory() {
        _state.update { it.copy(categoriesUi = it.categoriesUi.copy(editor = CategoryEditorMode.Create)) }
    }

    fun openEditCategory(category: UserCategoryWithCount) {
        _state.update {
            it.copy(categoriesUi = it.categoriesUi.copy(editor = CategoryEditorMode.Edit(category)))
        }
    }

    fun dismissCategoryEditor() {
        _state.update { it.copy(categoriesUi = it.categoriesUi.copy(editor = null)) }
    }

    fun saveCategoryEditor(name: String, color: androidx.compose.ui.graphics.Color) {
        val mode = _state.value.categoriesUi.editor ?: return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    when (mode) {
                        CategoryEditorMode.Create ->
                            repository.categories.upsertCategory(null, name, color)
                        is CategoryEditorMode.Edit ->
                            repository.categories.upsertCategory(mode.category.id, name, color)
                    }
                }
            }.onSuccess { categoryId ->
                dismissCategoryEditor()
                loadCategoriesData(
                    refreshDashboard = mode !is CategoryEditorMode.Create,
                    scrollToCategoryId = if (mode is CategoryEditorMode.Create) categoryId else null,
                )
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "保存分类失败") }
            }
        }
    }

    fun setCategoriesScroll(index: Int, offset: Int) {
        _state.update {
            it.copy(
                categoriesUi = it.categoriesUi.copy(
                    listFirstVisibleIndex = index,
                    listFirstVisibleOffset = offset,
                ),
            )
        }
    }

    fun consumeScrollToCategory() {
        _state.update {
            it.copy(categoriesUi = it.categoriesUi.copy(scrollToCategoryId = null))
        }
    }

    fun requestDeleteCategory(category: UserCategoryWithCount) {
        _state.update { it.copy(categoriesUi = it.categoriesUi.copy(deleteTarget = category)) }
    }

    fun dismissDeleteCategory() {
        _state.update { it.copy(categoriesUi = it.categoriesUi.copy(deleteTarget = null)) }
    }

    fun confirmDeleteCategory() {
        val target = _state.value.categoriesUi.deleteTarget ?: return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { repository.categories.deleteCategory(target.id) }
            }.onSuccess {
                dismissDeleteCategory()
                loadCategoriesData(refreshDashboard = true)
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "删除分类失败") }
            }
        }
    }

    fun openAddAppToCategory(category: UserCategoryWithCount) {
        _state.update {
            it.copy(
                categoriesUi = it.categoriesUi.copy(
                    addAppTarget = category,
                    addAppSearchQuery = "",
                ),
            )
        }
    }

    fun dismissAddAppPicker() {
        _state.update {
            it.copy(
                categoriesUi = it.categoriesUi.copy(
                    addAppTarget = null,
                    addAppSearchQuery = "",
                ),
            )
        }
    }

    fun addAppToCategory(app: AppCategoryAssignment) {
        addAppsToCategory(listOf(app))
    }

    fun addAppsToCategory(apps: List<AppCategoryAssignment>) {
        val target = _state.value.categoriesUi.addAppTarget ?: return
        if (apps.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    for (app in apps) {
                        repository.categories.assignApp(app.packageName, target.id, app.label)
                    }
                }
            }.onSuccess {
                dismissAddAppPicker()
                loadCategoriesData(refreshDashboard = true)
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "添加失败") }
            }
        }
    }

    fun removeAppFromCategory(category: UserCategoryWithCount, app: AppCategoryAssignment) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    repository.categories.removeAppFromCategory(app.packageName, app.label)
                }
            }.onSuccess {
                loadCategoriesData(refreshDashboard = true)
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "移除失败") }
            }
        }
    }

    private fun loadCategoriesData(
        refreshDashboard: Boolean = false,
        scrollToCategoryId: String? = null,
    ) {
        viewModelScope.launch {
            val hadData = _state.value.categoriesUi.categoriesWithApps.isNotEmpty()
            // 已有列表时静默刷新，避免整页 Loading 白屏并丢掉滚动位置
            if (!hadData) {
                _state.update { it.copy(categoriesUi = it.categoriesUi.copy(loading = true)) }
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    val withApps = repository.categories.listCategoriesWithApps()
                    val allApps = repository.categories.listInstalledAppsForPicker()
                    withApps to allApps
                }
            }.onSuccess { (withApps, allApps) ->
                _state.update {
                    it.copy(
                        categoriesUi = it.categoriesUi.copy(
                            loading = false,
                            categoriesWithApps = withApps,
                            allApps = allApps,
                            scrollToCategoryId = scrollToCategoryId
                                ?: it.categoriesUi.scrollToCategoryId,
                        ),
                    )
                }
                if (refreshDashboard && _state.value.dataSource == DataSource.PHONE) {
                    reload()
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        categoriesUi = it.categoriesUi.copy(loading = false),
                        error = e.message ?: "加载分类失败",
                    )
                }
            }
        }
    }

    fun openDashboard() {
        _state.update {
            it.copy(
                screen = AppScreen.DASHBOARD,
                frames = emptyList(),
                frameAppPackage = null,
                hindsightAppDetail = null,
                hindsightAppDetailLoading = false,
                categoryUsageDetail = null,
                frameSearchHits = emptyList(),
                frameSearchHitIndex = 0,
                frameSearchMessage = null,
                frameSearchLoading = false,
                frameSearchLoadingMore = false,
                frameSearchTotal = null,
                frameSearchHasMore = false,
            )
        }
        frameSearchAnchor = null
        frameSearchCursor = null
        frameSearchParams = null
        frameSearchJob?.cancel()
        frameSearchCountJob?.cancel()
    }

    fun openHindsightAppDetail(app: AppUsageItem) {
        if (_state.value.dataSource != DataSource.HINDSIGHT_CLOUD) return
        _state.update {
            it.copy(
                screen = AppScreen.HINDSIGHT_APP_DETAIL,
                hindsightAppDetail = null,
                hindsightAppDetailLoading = true,
            )
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    hindsightAggregator.loadAppDetail(
                        processName = app.packageName,
                        period = _state.value.period,
                        offset = _state.value.offset,
                        hourFilter = _state.value.selectedHour,
                    )
                }
            }.onSuccess { detail ->
                hindsightIcons.ensureLoaded(listOf(detail.processName))
                _state.update {
                    it.copy(
                        hindsightAppDetail = detail,
                        hindsightAppDetailLoading = false,
                        hindsightIconEpoch = it.hindsightIconEpoch + 1,
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        hindsightAppDetailLoading = false,
                        screen = AppScreen.DASHBOARD,
                        error = e.message ?: "加载应用详情失败",
                    )
                }
            }
        }
    }

    fun closeHindsightAppDetail() {
        _state.update {
            it.copy(
                screen = AppScreen.DASHBOARD,
                hindsightAppDetail = null,
                hindsightAppDetailLoading = false,
            )
        }
    }

    fun setDashboardAppQuery(query: String) {
        _state.update { it.copy(dashboardAppQuery = query) }
    }

    fun setDashboardScroll(index: Int, offset: Int) {
        val s = _state.value
        if (s.dashboardFirstVisibleIndex == index && s.dashboardFirstVisibleOffset == offset) return
        _state.update {
            it.copy(dashboardFirstVisibleIndex = index, dashboardFirstVisibleOffset = offset)
        }
    }

    fun setHindsightListScroll(index: Int, offset: Int) {
        val s = _state.value
        if (s.hindsightListFirstVisibleIndex == index && s.hindsightListFirstVisibleOffset == offset) {
            return
        }
        _state.update {
            it.copy(
                hindsightListFirstVisibleIndex = index,
                hindsightListFirstVisibleOffset = offset,
            )
        }
    }

    fun setPeriod(period: StatsPeriod) {
        if (_state.value.period == period) return
        timelineLoadedOffset = null
        // 立刻清掉旧 summary，避免日/周/月切换瞬间用错图（如周视图先只画「今天」一根柱）
        _state.update {
            it.copy(
                period = period,
                offset = 0,
                selectedHour = null,
                summary = null,
                loading = true,
                dashboardFirstVisibleIndex = 0,
                dashboardFirstVisibleOffset = 0,
                hindsightListFirstVisibleIndex = 0,
                hindsightListFirstVisibleOffset = 0,
                dayViewMode = DayViewMode.CHART,
                timeline = emptyList(),
                timelineDrillStack = emptyList(),
                timelineLoading = false,
            )
        }
        reload()
    }

    fun setTimelineGranularity(granularity: TimelineGranularity) {
        val s = _state.value
        if (s.timelineGranularity == granularity && s.timelineDrillStack.isEmpty()) return
        _state.update {
            it.copy(timelineGranularity = granularity, timelineDrillStack = emptyList())
        }
    }

    /** 点击时/分堆叠时段：进入下一级更细视图，仅显示该时段 */
    fun drillIntoTimelineBucket(bucketStart: Long) {
        val next = when (_state.value.effectiveTimelineGranularity) {
            TimelineGranularity.HOUR ->
                TimelineDrillLevel(TimelineGranularity.MINUTE, bucketStart, bucketStart + 3_600_000L)
            TimelineGranularity.MINUTE ->
                TimelineDrillLevel(TimelineGranularity.SECOND, bucketStart, bucketStart + 60_000L)
            TimelineGranularity.SECOND -> return
        }
        _state.update { it.copy(timelineDrillStack = it.timelineDrillStack + next) }
    }

    fun timelineDrillUp() {
        _state.update { it.copy(timelineDrillStack = it.timelineDrillStack.dropLast(1)) }
    }

    fun setDayViewMode(mode: DayViewMode) {
        if (_state.value.dayViewMode == mode) return
        _state.update { it.copy(dayViewMode = mode) }
        if (mode == DayViewMode.TIMELINE) {
            // 已预加载则即时展示，避免点击卡顿
            val offset = _state.value.offset
            if (timelineLoadedOffset != offset || _state.value.timeline.isEmpty()) {
                loadTimeline(sync = false)
            }
        }
    }

    /** 日 ↔ 周 ↔ 月 */
    fun shiftPeriod(delta: Int) {
        val order = listOf(StatsPeriod.DAY, StatsPeriod.WEEK, StatsPeriod.MONTH)
        val idx = order.indexOf(_state.value.period)
        val next = order.getOrNull(idx + delta) ?: return
        setPeriod(next)
    }

    fun shiftOffset(delta: Int) {
        applyOffset((_state.value.offset + delta).coerceAtMost(0))
    }

    fun jumpToCurrent() {
        applyOffset(0)
    }

    /** 日跳到该日；周跳到该日所在周；月跳到该日所在月。不能晚于今天。 */
    fun jumpToDate(date: LocalDate) {
        val today = LocalDate.now()
        if (date.isAfter(today)) return
        val offset = when (_state.value.period) {
            StatsPeriod.DAY -> ChronoUnit.DAYS.between(today, date).toInt()
            StatsPeriod.WEEK -> {
                val thisWeek = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val target = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                ChronoUnit.WEEKS.between(thisWeek, target).toInt()
            }
            StatsPeriod.MONTH -> ChronoUnit.MONTHS.between(
                today.withDayOfMonth(1),
                date.withDayOfMonth(1),
            ).toInt()
        }
        applyOffset(offset.coerceAtMost(0))
    }

    private fun applyOffset(next: Int) {
        if (next == _state.value.offset) return
        timelineLoadedOffset = null
        _state.update {
            it.copy(
                offset = next,
                selectedHour = null,
                summary = null,
                loading = true,
                timeline = emptyList(),
                timelineDrillStack = emptyList(),
                timelineLoading = false,
                dashboardFirstVisibleIndex = 0,
                dashboardFirstVisibleOffset = 0,
                hindsightListFirstVisibleIndex = 0,
                hindsightListFirstVisibleOffset = 0,
            )
        }
        reload()
    }

    fun selectHour(hour: Int?) {
        _state.update {
            val next = if (it.selectedHour == hour) null else hour
            it.copy(selectedHour = next)
        }
    }

    fun openExportDialog() {
        _state.update { it.copy(showExportDialog = true, message = null) }
    }

    fun dismissExportDialog() {
        _state.update { it.copy(showExportDialog = false) }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }

    fun exportPeriod(
        period: StatsPeriod,
        includeScreenTexts: Boolean = true,
        useCurrentOffset: Boolean = true,
    ) {
        if (!_state.value.hasPermission || _state.value.exporting) return
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            _state.update {
                it.copy(exporting = true, showExportDialog = false, message = null, error = null)
            }
            val offset = if (useCurrentOffset && _state.value.period == period) {
                _state.value.offset
            } else {
                0
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    val summary = repository.loadSummary(period, offset)
                    val frameTexts = if (includeScreenTexts) {
                        val privacy = repository.listPrivacyApps().map { it.packageName }.toSet()
                        repository.loadExportFrameTextsForPeriod(
                            period,
                            offset,
                            excludePackages = privacy,
                        )
                    } else {
                        null
                    }
                    val timeline = repository.loadTimelineForPeriod(period, offset, sync = false)
                    val app = getApplication<Application>()
                    val result = UsageExportWriter.writeAndGetShareUri(
                        context = app,
                        summary = summary,
                        frameTexts = frameTexts,
                        timeline = timeline,
                        appLabelOf = repository::appLabel,
                        includeScreenTexts = includeScreenTexts,
                    )
                    result to UsageExportWriter.shareIntent(app, result)
                }
            }.onSuccess { (result, intent) ->
                _state.update { it.copy(exporting = false, message = "已生成 ${result.fileName}") }
                _exportEvents.emit(ExportEvent.Share(intent))
            }.onFailure { e ->
                _state.update {
                    it.copy(exporting = false, error = exportFailureMessage(e))
                }
            }
        }
    }

    fun exportDateRange(
        start: LocalDate,
        end: LocalDate,
        includeScreenTexts: Boolean = true,
    ) {
        if (!_state.value.hasPermission || _state.value.exporting) return
        if (end.isBefore(start)) return
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            _state.update {
                it.copy(exporting = true, showExportDialog = false, message = null, error = null)
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    val summary = repository.loadSummaryForDateRange(start, end)
                    val frameTexts = if (includeScreenTexts) {
                        val privacy = repository.listPrivacyApps().map { it.packageName }.toSet()
                        repository.loadExportFrameTextsForDateRange(
                            start,
                            end,
                            excludePackages = privacy,
                        )
                    } else {
                        null
                    }
                    val timeline = repository.loadTimelineForDateRange(start, end, sync = false)
                    val app = getApplication<Application>()
                    val result = UsageExportWriter.writeAndGetShareUri(
                        context = app,
                        summary = summary,
                        frameTexts = frameTexts,
                        timeline = timeline,
                        appLabelOf = repository::appLabel,
                        includeScreenTexts = includeScreenTexts,
                    )
                    result to UsageExportWriter.shareIntent(app, result)
                }
            }.onSuccess { (result, intent) ->
                _state.update { it.copy(exporting = false, message = "已生成 ${result.fileName}") }
                _exportEvents.emit(ExportEvent.Share(intent))
            }.onFailure { e ->
                _state.update {
                    it.copy(exporting = false, error = exportFailureMessage(e))
                }
            }
        }
    }

    private fun exportFailureMessage(e: Throwable): String {
        val hint = e.message.orEmpty()
        return when {
            e is OutOfMemoryError || hint.contains("OutOfMemory", ignoreCase = true) ->
                "导出数据过大，内存不足。请缩小日期范围后重试"
            hint.contains("CursorWindow", ignoreCase = true) ||
                hint.contains("Row too big", ignoreCase = true) ->
                "画面数据过多，无法一次读出。请缩小日期范围后重试"
            hint.isNotBlank() -> hint
            else -> "导出失败"
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        if (_state.value.themeMode == mode) return
        _state.update { it.copy(themeMode = mode) }
        ThemePrefs.write(getApplication(), mode)
        ThemePrefs.applyNightMode(getApplication(), mode)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.updateThemeMode(mode.storageValue)
            }
        }
    }

    fun setFrameRecordingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val interval = _state.value.frameInterval
            withContext(Dispatchers.IO) {
                repository.updateFrameSettings(enabled, interval)
            }
            _state.update { it.copy(frameRecordingEnabled = enabled) }
            val app = getApplication<Application>()
            val snap = AccessibilityWatchdog.snapshot(app)
            if (enabled && !snap.operational) {
                _state.update {
                    it.copy(
                        message = when {
                            snap.stale ->
                                "无障碍已失效（开关可能仍显示开启）。请到系统设置关掉再打开「留迹画面记录」。"
                            snap.legacyListed ->
                                "请先在系统无障碍中开启「留迹画面记录」；若仍开着旧的「留迹」项请先关闭再开本项"
                            else ->
                                "请先在系统无障碍中开启「留迹画面记录」"
                        },
                    )
                }
                if (snap.stale) {
                    AccessibilityWatchdog.checkAndNotify(app, forceNotify = true)
                }
            }
            FrameRecorderService.syncWithSettings(getApplication(), enabled)
            loadSettings()
        }
    }

    fun setFrameInterval(interval: FrameInterval) {
        viewModelScope.launch {
            val enabled = _state.value.frameRecordingEnabled
            withContext(Dispatchers.IO) {
                repository.updateFrameSettings(enabled, interval)
            }
            _state.update { it.copy(frameInterval = interval) }
            if (enabled) {
                FrameRecorderService.syncWithSettings(getApplication(), true)
            }
        }
    }

    fun setFrameBlacklistSearch(query: String) {
        _state.update { it.copy(frameBlacklistSearch = query) }
    }

    fun openFrameBlacklistPicker() {
        viewModelScope.launch {
            val blocked = _state.value.frameBlacklist.map { it.packageName }.toSet()
            val apps = withContext(Dispatchers.IO) {
                repository.categories.listInstalledAppsForPicker()
            }.filter { it.packageName !in blocked }
            _state.update {
                it.copy(
                    frameBlacklistPickerOpen = true,
                    frameBlacklistSearch = "",
                    frameBlacklistCandidates = apps,
                )
            }
        }
    }

    fun dismissFrameBlacklistPicker() {
        _state.update {
            it.copy(
                frameBlacklistPickerOpen = false,
                frameBlacklistSearch = "",
                frameBlacklistCandidates = emptyList(),
            )
        }
    }

    fun addToFrameBlacklist(apps: List<AppCategoryAssignment>) {
        if (apps.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val dao = com.liuji.xiaoqi.data.db.UsageDatabase
                        .getInstance(getApplication()).usageDao()
                    for (app in apps) {
                        FrameBlacklistStore.add(
                            dao,
                            app.packageName,
                            app.label,
                            FrameBlacklistStore.SOURCE_USER,
                        )
                    }
                    FrameBlacklistStore.listActive(dao) to FrameBlacklistStore.listPending(dao)
                }
            }.onSuccess { (items, pending) ->
                dismissFrameBlacklistPicker()
                _state.update {
                    it.copy(frameBlacklist = items, frameBlacklistPending = pending)
                }
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "加入黑名单失败") }
            }
        }
    }

    fun removeFromFrameBlacklist(item: FrameBlacklistItem) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val dao = com.liuji.xiaoqi.data.db.UsageDatabase
                        .getInstance(getApplication()).usageDao()
                    FrameBlacklistStore.removeByUser(dao, item.packageName, item.label)
                    FrameBlacklistStore.listActive(dao)
                }
            }.onSuccess { items ->
                _state.update { it.copy(frameBlacklist = items) }
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "移除黑名单失败") }
            }
        }
    }

    fun confirmFrameBlacklistPending(item: FrameBlacklistItem) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val dao = com.liuji.xiaoqi.data.db.UsageDatabase
                        .getInstance(getApplication()).usageDao()
                    FrameBlacklistStore.confirmPending(dao, item.packageName)
                    FrameBlacklistStore.listActive(dao) to FrameBlacklistStore.listPending(dao)
                }
            }.onSuccess { (items, pending) ->
                _state.update {
                    it.copy(frameBlacklist = items, frameBlacklistPending = pending)
                }
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "加入黑名单失败") }
            }
        }
    }

    fun dismissFrameBlacklistPending(item: FrameBlacklistItem) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val dao = com.liuji.xiaoqi.data.db.UsageDatabase
                        .getInstance(getApplication()).usageDao()
                    FrameBlacklistStore.removeByUser(dao, item.packageName, item.label)
                    FrameBlacklistStore.listPending(dao)
                }
            }.onSuccess { pending ->
                _state.update { it.copy(frameBlacklistPending = pending) }
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "忽略候选失败") }
            }
        }
    }

    fun setPrivacyAppSearch(query: String) {
        _state.update { it.copy(privacyAppSearch = query) }
    }

    fun openPrivacyAppPicker() {
        viewModelScope.launch {
            val blocked = _state.value.privacyApps.map { it.packageName }.toSet()
            val apps = withContext(Dispatchers.IO) {
                repository.categories.listInstalledAppsForPicker()
            }.filter { it.packageName !in blocked }
            _state.update {
                it.copy(
                    privacyAppPickerOpen = true,
                    privacyAppSearch = "",
                    privacyAppCandidates = apps,
                )
            }
        }
    }

    fun dismissPrivacyAppPicker() {
        _state.update {
            it.copy(
                privacyAppPickerOpen = false,
                privacyAppSearch = "",
                privacyAppCandidates = emptyList(),
            )
        }
    }

    fun addPrivacyApps(apps: List<AppCategoryAssignment>) {
        if (apps.isEmpty()) {
            dismissPrivacyAppPicker()
            return
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    apps.forEach { app ->
                        repository.addPrivacyApp(app.packageName, app.label)
                    }
                    repository.listPrivacyApps()
                }
            }.onSuccess { items ->
                dismissPrivacyAppPicker()
                _state.update { it.copy(privacyApps = items) }
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "添加隐私应用失败") }
            }
        }
    }

    fun removePrivacyApp(item: PrivacyAppEntity) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    repository.removePrivacyApp(item.packageName)
                    repository.listPrivacyApps()
                }
            }.onSuccess { items ->
                _state.update { it.copy(privacyApps = items) }
            }.onFailure { e ->
                _state.update { it.copy(error = e.message ?: "移除隐私应用失败") }
            }
        }
    }

    fun openAppFrames(app: AppUsageItem) {
        if (_state.value.dataSource == DataSource.HINDSIGHT_CLOUD) {
            openHindsightAppDetail(app)
            return
        }
        openAppFramesInternal(app.packageName, app.label) {
            repository.loadFramesForPackage(
                app.packageName,
                _state.value.period,
                _state.value.offset,
            )
        }
    }

    /** 画面记录 Tab：默认近 7 天（含今天） */
    fun openAppFramesLast7Days(app: AppUsageItem) {
        openAppFramesInternal(app.packageName, app.label) {
            repository.loadFramesForPackageLast7Days(app.packageName)
        }
    }

    private fun openAppFramesInternal(
        packageName: String,
        label: String,
        loader: suspend () -> List<UiFrameSnapshot>,
    ) {
        _state.update {
            it.copy(
                screen = AppScreen.FRAME_VIEWER,
                frameAppPackage = packageName,
                frameAppLabel = label,
                frames = emptyList(),
                frameIndex = 0,
                framesLoading = true,
                frameSearchHits = emptyList(),
                frameSearchHitIndex = 0,
                frameSearchMessage = null,
                frameSearchQuery = "",
                frameSearchKeywords = listOf(""),
                frameSearchLoadingMore = false,
                frameSearchTotal = null,
                frameSearchHasMore = false,
            )
        }
        frameSearchCursor = null
        frameSearchParams = null
        frameSearchJob?.cancel()
        frameSearchCountJob?.cancel()
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { loader() }
            }.onSuccess { frames ->
                _state.update {
                    it.copy(frames = frames, frameIndex = 0, framesLoading = false)
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(framesLoading = false, error = e.message ?: "加载画面失败")
                }
            }
        }
    }

    /** 调整画面记录分区顺序（不含「最近使用」）；同步写入分类 sort_order。 */
    fun reorderFrameBrowseCategories(orderedIds: List<String>) {
        if (orderedIds.isEmpty()) return
        viewModelScope.launch {
            _state.update { s ->
                val recent = s.frameBrowseCategories.filter {
                    it.categoryId == FRAME_BROWSE_RECENT_ID
                }
                val byId = s.frameBrowseCategories
                    .filter { it.categoryId != FRAME_BROWSE_RECENT_ID }
                    .associateBy { it.categoryId }
                val reordered = orderedIds.mapNotNull { byId[it] }
                val leftover = byId.values.filter { it.categoryId !in orderedIds.toSet() }
                s.copy(frameBrowseCategories = recent + reordered + leftover)
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    repository.categories.reorderCategories(orderedIds)
                }
                if (_state.value.categoriesUi.categoriesWithApps.isNotEmpty()) {
                    loadCategoriesData()
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(error = e.message ?: "调整分区顺序失败")
                }
                loadFrameBrowseData()
            }
        }
    }

    fun loadFrameBrowseData() {
        if (_state.value.frameBrowseLoading) return
        viewModelScope.launch {
            val had = _state.value.frameBrowseCategories.isNotEmpty()
            if (!had) {
                _state.update { it.copy(frameBrowseLoading = true) }
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    val framePkgs = repository.distinctFramePackages()
                        .filter { it.isNotBlank() }
                    val assignmentByPkg = repository.categories.listInstalledAppsForPicker()
                        .associateBy { it.packageName }
                    val items = framePkgs.map { pkg ->
                        val a = assignmentByPkg[pkg]
                        val count = repository.countFramesForPackageLast7Days(pkg)
                        AppUsageItem(
                            packageName = pkg,
                            label = a?.label ?: repository.appLabel(pkg),
                            categoryId = a?.categoryId ?: Categories.Other.id,
                            millis = count,
                            categoryName = a?.categoryName ?: Categories.Other.name,
                            categoryColor = a?.categoryColor ?: Categories.Other.color,
                        )
                    }
                    val byPkg = items.associateBy { it.packageName }
                    val recentPkgs = repository.recentFramePackages(8)
                    val recentApps = recentPkgs.mapNotNull { byPkg[it] }
                    val recentSection = if (recentApps.isEmpty()) {
                        null
                    } else {
                        FrameBrowseCategory(
                            categoryId = FRAME_BROWSE_RECENT_ID,
                            categoryName = "最近使用",
                            categoryColor = Accent,
                            apps = recentApps,
                            totalFrameCount = recentApps.sumOf { it.millis },
                        )
                    }
                    val catOrder = repository.categories.listCategoriesWithCounts()
                    val byCategory = catOrder.mapNotNull { cat ->
                        val apps = items
                            .filter { it.categoryId == cat.id }
                            .sortedByDescending { it.millis }
                        if (apps.isEmpty()) {
                            null
                        } else {
                            FrameBrowseCategory(
                                categoryId = cat.id,
                                categoryName = cat.name,
                                categoryColor = cat.color,
                                apps = apps,
                                totalFrameCount = apps.sumOf { it.millis },
                            )
                        }
                    }
                    listOfNotNull(recentSection) + byCategory
                }
            }.onSuccess { cats ->
                _state.update {
                    it.copy(frameBrowseCategories = cats, frameBrowseLoading = false)
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        frameBrowseLoading = false,
                        error = e.message ?: "加载画面应用失败",
                    )
                }
            }
        }
    }

    fun setFrameIndex(index: Int) {
        val size = _state.value.frames.size
        if (size == 0) return
        _state.update { it.copy(frameIndex = index.coerceIn(0, size - 1)) }
    }

    fun setFrameSearchQuery(query: String) {
        _state.update { it.copy(frameSearchQuery = query, frameSearchMessage = null) }
    }

    fun setFrameSearchMulti(enabled: Boolean) {
        _state.update { state ->
            val keywords = if (!enabled) {
                state.frameSearchKeywords
            } else if (state.frameSearchKeywords.all { it.isBlank() }) {
                val seeded = state.frameSearchQuery.trim()
                if (seeded.isEmpty()) listOf("") else listOf(seeded)
            } else {
                state.frameSearchKeywords
            }
            state.copy(
                frameSearchMulti = enabled,
                frameSearchKeywords = keywords,
                frameSearchMessage = null,
            )
        }
    }

    fun updateFrameSearchKeyword(index: Int, value: String) {
        _state.update { state ->
            if (index !in state.frameSearchKeywords.indices) return@update state
            val next = state.frameSearchKeywords.toMutableList()
            next[index] = value
            state.copy(frameSearchKeywords = next, frameSearchMessage = null)
        }
    }

    fun addFrameSearchKeyword() {
        _state.update { it.copy(frameSearchKeywords = it.frameSearchKeywords + "") }
    }

    fun removeFrameSearchKeyword(index: Int) {
        _state.update { state ->
            if (state.frameSearchKeywords.size <= 1) return@update state
            if (index !in state.frameSearchKeywords.indices) return@update state
            state.copy(
                frameSearchKeywords = state.frameSearchKeywords.filterIndexed { i, _ -> i != index },
                frameSearchMessage = null,
            )
        }
    }

    fun setFrameSearchMatchAll(matchAll: Boolean) {
        _state.update { it.copy(frameSearchMatchAll = matchAll, frameSearchMessage = null) }
    }

    fun setFrameSearchScope(scope: FrameSearchScope) {
        _state.update { it.copy(frameSearchScope = scope) }
    }

    /** 单应用范围：恰好一包 */
    fun setFrameSearchSinglePackage(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        _state.update {
            it.copy(
                frameSearchPackages = setOf(pkg),
                frameSearchScope = FrameSearchScope.CURRENT,
                frameSearchMessage = null,
            )
        }
    }

    /** 多个应用范围 */
    fun setFrameSearchPackages(packages: Set<String>) {
        _state.update {
            it.copy(
                frameSearchPackages = packages,
                frameSearchScope = if (packages.isEmpty()) {
                    FrameSearchScope.ALL
                } else {
                    FrameSearchScope.PICKED
                },
                frameSearchMessage = null,
            )
        }
    }

    /** 帧查看器打开搜索：预填当前 App 为「单应用」 */
    fun openFrameSearchFromViewer() {
        val pkg = _state.value.frameAppPackage?.trim().orEmpty()
        _state.update {
            it.copy(
                frameSearchScope = if (pkg.isNotEmpty()) {
                    FrameSearchScope.CURRENT
                } else {
                    FrameSearchScope.ALL
                },
                frameSearchPackages = if (pkg.isNotEmpty()) setOf(pkg) else emptySet(),
                frameSearchMessage = null,
            )
        }
    }

    /** 画面记录 Tab 打开搜索：默认全部应用 */
    fun openFrameSearchFromBrowse() {
        _state.update {
            it.copy(
                frameSearchScope = FrameSearchScope.ALL,
                frameSearchPackages = emptySet(),
                frameSearchMessage = null,
            )
        }
    }

    fun loadFrameSearchCategories() {
        if (_state.value.frameSearchCategories.isNotEmpty() ||
            _state.value.frameSearchCategoriesLoading
        ) {
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(frameSearchCategoriesLoading = true) }
            runCatching {
                withContext(Dispatchers.IO) { repository.categories.listCategoriesWithApps() }
            }.onSuccess { categories ->
                _state.update {
                    it.copy(
                        frameSearchCategories = categories,
                        frameSearchCategoriesLoading = false,
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        frameSearchCategoriesLoading = false,
                        frameSearchMessage = e.message ?: "加载应用分类失败",
                    )
                }
            }
        }
    }

    fun applyFrameDateFilter(epochDay: Long, startMinute: Int, endMinute: Int) {
        val pkg = _state.value.frameAppPackage ?: return
        val date = LocalDate.ofEpochDay(epochDay)
        val zone = ZoneId.systemDefault()
        val startMinuteClamped = startMinute.coerceIn(0, 23 * 60 + 59)
        val endMinuteClamped = endMinute.coerceIn(startMinuteClamped, 23 * 60 + 59)
        val startMillis = date.atTime(startMinuteClamped / 60, startMinuteClamped % 60)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val endMillis = date.atTime(endMinuteClamped / 60, endMinuteClamped % 60)
            .plusMinutes(1)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        viewModelScope.launch {
            _state.update { it.copy(framesLoading = true) }
            runCatching {
                withContext(Dispatchers.IO) {
                    repository.loadFramesForPackageBetween(pkg, startMillis, endMillis)
                }
            }.onSuccess { frames ->
                _state.update {
                    it.copy(frames = frames, frameIndex = 0, framesLoading = false)
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(framesLoading = false, error = e.message ?: "按日期加载画面失败")
                }
            }
        }
    }

    fun clearFrameDateFilter() {
        val pkg = _state.value.frameAppPackage ?: return
        val period = _state.value.period
        val offset = _state.value.offset
        viewModelScope.launch {
            _state.update { it.copy(framesLoading = true) }
            runCatching {
                withContext(Dispatchers.IO) {
                    repository.loadFramesForPackage(pkg, period, offset)
                }
            }.onSuccess { frames ->
                _state.update {
                    it.copy(frames = frames, frameIndex = 0, framesLoading = false)
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(framesLoading = false, error = e.message ?: "恢复画面失败")
                }
            }
        }
    }

    fun setFrameSearchStrict(value: Boolean) {
        _state.update { it.copy(frameSearchStrict = value) }
    }

    fun setFrameSearchDateMode(mode: FrameSearchDateMode) {
        val today = LocalDate.now().toEpochDay()
        _state.update { s ->
            val single = if (s.frameSearchSingleEpochDay > 0L) {
                s.frameSearchSingleEpochDay
            } else {
                today
            }
            val rangeStart = if (s.frameSearchRangeStartEpochDay > 0L) {
                s.frameSearchRangeStartEpochDay
            } else {
                today
            }
            val rangeEnd = if (s.frameSearchRangeEndEpochDay > 0L) {
                s.frameSearchRangeEndEpochDay.coerceAtLeast(rangeStart)
            } else {
                today
            }
            s.copy(
                frameSearchDateMode = mode,
                frameSearchSingleEpochDay = single,
                frameSearchRangeStartEpochDay = rangeStart,
                frameSearchRangeEndEpochDay = rangeEnd,
                frameSearchMessage = null,
            )
        }
    }

    fun setFrameSearchSingleDay(epochDay: Long) {
        _state.update {
            it.copy(
                frameSearchDateMode = FrameSearchDateMode.SINGLE,
                frameSearchSingleEpochDay = epochDay,
                frameSearchMessage = null,
            )
        }
    }

    fun setFrameSearchDateRange(startEpochDay: Long, endEpochDay: Long) {
        val start = minOf(startEpochDay, endEpochDay)
        val end = maxOf(startEpochDay, endEpochDay)
        _state.update {
            it.copy(
                frameSearchDateMode = FrameSearchDateMode.RANGE,
                frameSearchRangeStartEpochDay = start,
                frameSearchRangeEndEpochDay = end,
                frameSearchMessage = null,
            )
        }
    }

    /** 时间降序 ↔ 升序；若已有关键词则立即重搜 */
    fun toggleFrameSearchSort() {
        _state.update { it.copy(frameSearchSortDescending = !it.frameSearchSortDescending) }
        val s = _state.value
        val hasTerms = if (s.frameSearchMulti) {
            s.frameSearchKeywords.any { it.isNotBlank() }
        } else {
            s.frameSearchQuery.isNotBlank()
        }
        if (hasTerms) runFrameSearch()
    }

    /** 预览列表近底续页 */
    fun loadMoreFromSearchPreview() {
        val hits = _state.value.frameSearchHits
        if (hits.isEmpty()) return
        loadMoreFrameSearchHitsIfNeeded(hits.lastIndex, forceNearEnd = true)
    }

    fun runFrameSearch() {
        val multi = _state.value.frameSearchMulti
        val query = _state.value.frameSearchQuery.trim()
        val terms = if (multi) {
            _state.value.frameSearchKeywords.map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            listOfNotNull(query.takeIf { it.isNotEmpty() })
        }
        if (terms.isEmpty()) {
            _state.update {
                it.copy(
                    frameSearchHits = emptyList(),
                    frameSearchHitIndex = 0,
                    frameSearchTotal = null,
                    frameSearchHasMore = false,
                    frameSearchMessage = "请输入搜索关键词",
                )
            }
            return
        }
        if (_state.value.frameSearchLoading) return
        val scopePackages = when (_state.value.frameSearchScope) {
            FrameSearchScope.CURRENT -> {
                val pkg = _state.value.frameSearchPackages.firstOrNull()?.trim().orEmpty()
                    .ifEmpty { _state.value.frameAppPackage?.trim().orEmpty() }
                if (pkg.isEmpty()) {
                    _state.update { it.copy(frameSearchMessage = "请先选择应用") }
                    return
                }
                setOf(pkg)
            }
            FrameSearchScope.ALL -> null
            FrameSearchScope.PICKED -> {
                val picked = _state.value.frameSearchPackages
                if (picked.isEmpty()) {
                    _state.update { it.copy(frameSearchMessage = "请先选择应用") }
                    return
                }
                picked
            }
        }
        val strict = _state.value.frameSearchStrict
        val matchAll = multi && _state.value.frameSearchMatchAll
        val (startMillis, endMillis) = frameSearchDateRangeMillis(_state.value)
        val params = FrameSearchParams(
            query = query,
            scopePackages = scopePackages,
            strict = strict,
            terms = terms,
            matchAll = matchAll,
            allowFrameId = !multi,
            startMillis = startMillis,
            endMillisExclusive = endMillis,
            sortDescending = _state.value.frameSearchSortDescending,
        )
        frameSearchParams = params
        frameSearchCursor = null
        frameSearchJob?.cancel()
        frameSearchCountJob?.cancel()
        val indexMsg = _state.value.frameFtsProgress.message
        _state.update {
            it.copy(
                frameSearchLoading = true,
                frameSearchLoadingMore = false,
                frameSearchHits = emptyList(),
                frameSearchHitIndex = 0,
                frameSearchTotal = null,
                frameSearchHasMore = false,
                frameSearchMessage = indexMsg,
            )
        }
        frameSearchJob = viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    repository.searchFramesPage(
                        query = params.query,
                        scopePackages = params.scopePackages,
                        strict = params.strict,
                        terms = params.terms,
                        matchAll = params.matchAll,
                        allowFrameId = params.allowFrameId,
                        cursor = null,
                        limit = UsageRepository.FRAME_SEARCH_PAGE_SIZE,
                        startMillis = params.startMillis,
                        endMillisExclusive = params.endMillisExclusive,
                        descending = params.sortDescending,
                    )
                }
            }.onSuccess { page ->
                frameSearchCursor = page.nextCursor
                _state.update {
                    it.copy(
                        frameSearchHits = page.hits,
                        frameSearchHitIndex = 0,
                        frameSearchLoading = false,
                        frameSearchHasMore = page.nextCursor != null,
                        frameSearchMessage = when {
                            page.hits.isEmpty() -> "无匹配结果"
                            else -> it.frameFtsProgress.message
                        },
                    )
                }
                if (page.hits.isNotEmpty()) {
                    jumpToFrameSearchHit(0)
                    startFrameSearchCount(params)
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        frameSearchLoading = false,
                        frameSearchHits = emptyList(),
                        frameSearchHasMore = false,
                        frameSearchMessage = e.message ?: "搜索失败",
                    )
                }
            }
        }
    }

    private fun startFrameSearchCount(params: FrameSearchParams) {
        frameSearchCountJob?.cancel()
        frameSearchCountJob = viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    repository.countFrameHits(
                        query = params.query,
                        scopePackages = params.scopePackages,
                        strict = params.strict,
                        terms = params.terms,
                        matchAll = params.matchAll,
                        allowFrameId = params.allowFrameId,
                        startMillis = params.startMillis,
                        endMillisExclusive = params.endMillisExclusive,
                    )
                }
            }.onSuccess { total ->
                _state.update { it.copy(frameSearchTotal = total) }
            }.onFailure { e ->
                AppLog.w("FrameSearch", "计数失败: ${e.message}", e)
            }
        }
    }

    private fun loadMoreFrameSearchHitsIfNeeded(
        targetIndex: Int,
        forceNearEnd: Boolean = false,
    ) {
        val state = _state.value
        if (!state.frameSearchHasMore || state.frameSearchLoadingMore) return
        val params = frameSearchParams ?: return
        val cursor = frameSearchCursor ?: return
        // 接近已加载末尾时续页；预览滚动可强制以 lastIndex 触发
        if (!forceNearEnd && targetIndex < state.frameSearchHits.lastIndex - 4) return
        _state.update { it.copy(frameSearchLoadingMore = true) }
        frameSearchJob = viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    repository.searchFramesPage(
                        query = params.query,
                        scopePackages = params.scopePackages,
                        strict = params.strict,
                        terms = params.terms,
                        matchAll = params.matchAll,
                        allowFrameId = false,
                        cursor = cursor,
                        limit = UsageRepository.FRAME_SEARCH_PAGE_SIZE,
                        startMillis = params.startMillis,
                        endMillisExclusive = params.endMillisExclusive,
                        descending = params.sortDescending,
                    )
                }
            }.onSuccess { page ->
                frameSearchCursor = page.nextCursor
                _state.update {
                    it.copy(
                        frameSearchHits = it.frameSearchHits + page.hits,
                        frameSearchLoadingMore = false,
                        frameSearchHasMore = page.nextCursor != null,
                    )
                }
            }.onFailure { e ->
                AppLog.w("FrameSearch", "续页失败: ${e.message}", e)
                _state.update { it.copy(frameSearchLoadingMore = false) }
            }
        }
    }

    fun frameSearchPrev() {
        val hits = _state.value.frameSearchHits
        if (hits.isEmpty()) return
        val next = (_state.value.frameSearchHitIndex - 1).coerceAtLeast(0)
        jumpToFrameSearchHit(next)
    }

    fun frameSearchNext() {
        val hits = _state.value.frameSearchHits
        if (hits.isEmpty()) return
        val next = (_state.value.frameSearchHitIndex + 1).coerceAtMost(hits.lastIndex)
        jumpToFrameSearchHit(next)
        loadMoreFrameSearchHitsIfNeeded(next)
    }

    fun jumpToFrameSearchHit(index: Int) {
        val hits = _state.value.frameSearchHits
        if (hits.isEmpty()) return
        val i = index.coerceIn(0, hits.lastIndex)
        loadMoreFrameSearchHitsIfNeeded(i)
        val hit = hits[i]
        if (frameSearchAnchor == null) {
            val current = _state.value
            frameSearchAnchor = FrameSearchAnchor(
                packageName = current.frameAppPackage,
                label = current.frameAppLabel,
                frames = current.frames,
                index = current.frameIndex,
            )
        }
        _state.update { it.copy(frameSearchHitIndex = i) }
        val currentPkg = _state.value.frameAppPackage
        val alreadyLoaded = currentPkg == hit.packageName &&
            _state.value.frames.any { it.id == hit.frameId }
        if (alreadyLoaded) {
            _state.update { it.copy(screen = AppScreen.FRAME_VIEWER) }
            val idx = _state.value.frames.indexOfFirst { it.id == hit.frameId }
            if (idx >= 0) setFrameIndex(idx)
            return
        }
        // 同包但当前列表是「统计窗口」子集，或跨包：加载该包全时段帧
        _state.update {
            it.copy(
                screen = AppScreen.FRAME_VIEWER,
                framesLoading = true,
                frameAppPackage = hit.packageName,
                frameAppLabel = hit.appLabel.ifBlank { hit.packageName },
            )
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    repository.loadFramesForPackageAllTime(hit.packageName)
                }
            }.onSuccess { frames ->
                val idx = frames.indexOfFirst { it.id == hit.frameId }.coerceAtLeast(0)
                _state.update {
                    it.copy(
                        frames = frames,
                        frameIndex = if (frames.isEmpty()) 0 else idx,
                        framesLoading = false,
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        framesLoading = false,
                        frameSearchMessage = e.message ?: "加载匹配画面失败",
                    )
                }
            }
        }
    }

    /** 系统返回：回到这次搜索跳转前的画面。没有记录时返回 false。 */
    fun restoreFrameSearchOrigin(): Boolean {
        val anchor = frameSearchAnchor ?: return false
        frameSearchAnchor = null
        val index = anchor.index.coerceIn(0, (anchor.frames.size - 1).coerceAtLeast(0))
        _state.update {
            it.copy(
                frameAppPackage = anchor.packageName,
                frameAppLabel = anchor.label,
                frames = anchor.frames,
                frameIndex = index,
                framesLoading = false,
            )
        }
        return true
    }

    fun openUsageAccessSettings() = repository.usageAccessSettingsIntent()

    fun openAccessibilitySettings() = repository.accessibilitySettingsIntent()

    fun appIcon(packageName: String) = repository.loadAppIcon(packageName)

    /** 电脑云端：优先用同步的 icons.json，否则 null（色块占位） */
    fun hindsightAppIcon(processName: String) = hindsightIcons.getCached(processName)

    private fun loadSettings() {
        settingsJob?.cancel()
        settingsJob = viewModelScope.launch {
            val settings = withContext(Dispatchers.IO) { repository.getOrCreateSettings() }
            val count = withContext(Dispatchers.IO) {
                com.liuji.xiaoqi.data.db.UsageDatabase.getInstance(getApplication())
                    .usageDao().frameCount()
            }
            val blacklist = withContext(Dispatchers.IO) {
                val dao = com.liuji.xiaoqi.data.db.UsageDatabase
                    .getInstance(getApplication()).usageDao()
                FrameBlacklistStore.listActive(dao) to FrameBlacklistStore.listPending(dao)
            }
            val privacyApps = withContext(Dispatchers.IO) { repository.listPrivacyApps() }
            val account = hindsightSync.account()
            val lastSync = withContext(Dispatchers.IO) { hindsightSync.lastSyncAt() }
            val app = getApplication<Application>()
            val themeMode = ThemeMode.fromStorage(settings.themeMode)
            // 把库里的主题同步到启动用缓存（升级后首次打开也能对上）
            ThemePrefs.write(app, themeMode)
            ThemePrefs.applyNightMode(app, themeMode)
            // 切勿在这里写 accessibilityStale：会绕过防抖，数据加载前后各刷一次造成弹窗闪一下
            _state.update {
                it.copy(
                    themeMode = themeMode,
                    frameRecordingEnabled = settings.frameRecordingEnabled,
                    frameInterval = FrameInterval.fromMillis(settings.frameIntervalMs),
                    frameCount = count,
                    frameBlacklist = blacklist.first,
                    frameBlacklistPending = blacklist.second,
                    privacyApps = privacyApps,
                    // 密码只存加密库，不回填到 UI state
                    webDavAccount = account.copy(password = ""),
                    hindsightConfigured = account.configured,
                    hindsightLastSync = lastSync,
                )
            }
            applyAccessibilitySnapshot(app, notifyIfStale = false)
            FrameRecorderService.syncWithSettings(
                getApplication(),
                settings.frameRecordingEnabled,
            )
        }
    }

    private fun loadTimeline(sync: Boolean = false) {
        val offset = _state.value.offset
        val source = _state.value.dataSource
        timelineJob?.cancel()
        timelineJob = viewModelScope.launch {
            _state.update { it.copy(timelineLoading = true) }
            runCatching {
                withContext(Dispatchers.IO) {
                    when (source) {
                        DataSource.PHONE -> repository.loadDayTimeline(offset, sync = sync)
                        DataSource.HINDSIGHT_CLOUD -> hindsightAggregator.loadDayTimeline(offset)
                    }
                }
            }.onSuccess { list ->
                timelineLoadedOffset = offset
                _state.update {
                    it.copy(timeline = list, timelineLoading = false)
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        timelineLoading = false,
                        error = e.message ?: "时间线加载失败",
                    )
                }
            }
        }
    }

    private fun markLoaded() {
        lastLoadedLocalDate = java.time.LocalDate.now()
        lastLoadedAt = System.currentTimeMillis()
    }

    private fun reload() {
        val source = _state.value.dataSource
        if (source == DataSource.PHONE && !_state.value.hasPermission) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val period = _state.value.period
            val offset = _state.value.offset
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                )
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    when (source) {
                        DataSource.PHONE -> repository.loadSummary(period, offset)
                        DataSource.HINDSIGHT_CLOUD -> hindsightAggregator.loadSummary(period, offset)
                    }
                }
            }.onSuccess { summary ->
                // 快速连点切换时，丢弃过期请求结果
                if (_state.value.period != period || _state.value.offset != offset) return@onSuccess
                markLoaded()
                _state.update { it.copy(loading = false, summary = summary, error = null) }
                if (source == DataSource.HINDSIGHT_CLOUD) {
                    val names = summary.apps.map { it.packageName } +
                        summary.appsByHour.values.flatten().map { it.packageName }
                    hindsightIcons.ensureLoaded(names)
                    val devices = withContext(Dispatchers.IO) {
                        HindsightDatabase.getInstance(getApplication()).dao().devices()
                    }
                    val label = devices.firstOrNull()?.displayName ?: "Windows"
                    if (_state.value.period != period || _state.value.offset != offset) return@onSuccess
                    _state.update {
                        it.copy(
                            hindsightDeviceLabel = label,
                            hindsightIconEpoch = it.hindsightIconEpoch + 1,
                        )
                    }
                } else {
                    // 后台预热图标，避免列表首次出现时在主线程同步解码
                    viewModelScope.launch(Dispatchers.IO) {
                        summary.apps.take(24).forEach { app ->
                            repository.loadAppIcon(app.packageName)
                        }
                    }
                    if (period == StatsPeriod.DAY &&
                        _state.value.period == period &&
                        _state.value.offset == offset
                    ) {
                        loadTimeline(sync = false)
                    }
                }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (_state.value.period != period || _state.value.offset != offset) return@onFailure
                _state.update {
                    it.copy(loading = false, error = e.message ?: "加载失败")
                }
            }
        }
    }

    private companion object {
        const val RESUME_REFRESH_STALE_MS = 60_000L
        /** 名单开着但尚未绑定：冷启动常见，等一会儿再认定失效 */
        const val STALE_CONFIRM_DELAY_MS = 3_500L
    }
}

private data class FrameSearchAnchor(
    val packageName: String?,
    val label: String,
    val frames: List<UiFrameSnapshot>,
    val index: Int,
)

private data class FrameSearchParams(
    val query: String,
    val scopePackages: Set<String>?,
    val strict: Boolean,
    val terms: List<String>,
    val matchAll: Boolean,
    val allowFrameId: Boolean,
    val startMillis: Long? = null,
    val endMillisExclusive: Long? = null,
    val sortDescending: Boolean = true,
)

/** 按日期限制模式换算整天区间：[start 00:00, endExclusive)。 */
private fun frameSearchDateRangeMillis(state: UsageUiState): Pair<Long?, Long?> {
    val zone = ZoneId.systemDefault()
    return when (state.frameSearchDateMode) {
        FrameSearchDateMode.ALL -> null to null
        FrameSearchDateMode.SINGLE -> {
            val day = state.frameSearchSingleEpochDay.takeIf { it > 0L }
                ?: LocalDate.now().toEpochDay()
            val start = LocalDate.ofEpochDay(day).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = LocalDate.ofEpochDay(day).plusDays(1).atStartOfDay(zone)
                .toInstant().toEpochMilli()
            start to end
        }
        FrameSearchDateMode.RANGE -> {
            val today = LocalDate.now().toEpochDay()
            var startDay = state.frameSearchRangeStartEpochDay.takeIf { it > 0L } ?: today
            var endDay = state.frameSearchRangeEndEpochDay.takeIf { it > 0L } ?: today
            if (endDay < startDay) {
                val t = startDay
                startDay = endDay
                endDay = t
            }
            val start = LocalDate.ofEpochDay(startDay).atStartOfDay(zone)
                .toInstant().toEpochMilli()
            val end = LocalDate.ofEpochDay(endDay).plusDays(1).atStartOfDay(zone)
                .toInstant().toEpochMilli()
            start to end
        }
    }
}
