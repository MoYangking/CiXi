package com.moyang.e4.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moyang.e4.data.AddSource
import com.moyang.e4.data.AppSettings
import com.moyang.e4.data.CurrentRoundDashboard
import com.moyang.e4.data.HistoryQuizEntry
import com.moyang.e4.data.HistoryWord
import com.moyang.e4.data.LearningStatus
import com.moyang.e4.data.MemoryStrength
import com.moyang.e4.data.QuizMode
import com.moyang.e4.data.QuizRecordResult
import com.moyang.e4.data.ReviewBookType
import com.moyang.e4.data.ReviewBooksDashboard
import com.moyang.e4.data.ReviewBookWord
import com.moyang.e4.data.CurrentRoundWord
import com.moyang.e4.data.RoundHistory
import com.moyang.e4.data.WordEntry
import com.moyang.e4.data.WordSource
import com.moyang.e4.data.WordTextNormalizer
import com.moyang.e4.data.WrongQuestionBookWord
import com.moyang.e4.data.WrongQuestionDetail
import com.moyang.e4.reminder.ReminderKeepAliveReadyLevel
import com.moyang.e4.reminder.ReminderKeepAliveStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class AppTab(val label: String, val iconText: String) {
    ROUND("本轮", "轮"),
    ADD("添加", "添"),
    REVIEW("复习", "复"),
    HISTORY("记录", "记"),
    SETTINGS("设置", "设"),
}

private enum class AddTab(val label: String) {
    SEARCH("搜索添加"),
    BATCH("批量导入"),
}

private enum class ReviewShelf(
    val label: String,
    val title: String,
    val subtitle: String,
    val emptyTitle: String,
    val emptyText: String,
) {
    WRONG_WORDS(
        label = "错词本",
        title = "错词本",
        subtitle = "最近一次状态是“完全不会”的词会留在这里，适合做一轮集中回炉。",
        emptyTitle = "错词本还是空的",
        emptyText = "等你做题时出现“完全不会”的词，这里就会慢慢长出来。",
    ),
    FUZZY_WORDS(
        label = "模糊词本",
        title = "模糊词本",
        subtitle = "最近一次状态是“易混”的词会留在这里，适合做一轮辨析训练。",
        emptyTitle = "模糊词本还是空的",
        emptyText = "等你把题目标成“易混”，这里就会自动收集起来。",
    ),
    WRONG_QUESTIONS(
        label = "错题本",
        title = "错题本",
        subtitle = "历史上答错过的题会沉淀在这里，方便回看题面、答案和当时的误选。",
        emptyTitle = "错题本还是空的",
        emptyText = "等你做题时答错过题目，这里就会自动沉淀下来。",
    ),
}

private fun ReviewShelf.count(reviewBooks: ReviewBooksDashboard): Int = when (this) {
    ReviewShelf.WRONG_WORDS -> reviewBooks.wrongWords.size
    ReviewShelf.FUZZY_WORDS -> reviewBooks.fuzzyWords.size
    ReviewShelf.WRONG_QUESTIONS -> reviewBooks.wrongQuestions.size
}

private enum class ReviewSortOption(val label: String) {
    RECENT_WRONG("最近错题"),
    WRONG_COUNT("错题次数"),
}

private enum class QuestionModeFilter(val label: String) {
    ALL("全部题型"),
    EN_TO_ZH("英译中"),
    ZH_TO_EN("中译英"),
}

@Composable
fun CiXiAppScreen(
    viewModel: LearningViewModel,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAppDetailsSettings: () -> Unit,
    onRequestIgnoreBatteryOptimizations: () -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit,
) {
    val currentRoundDashboard by viewModel.currentRoundDashboard.collectAsStateWithLifecycle()
    val roundHistory by viewModel.roundHistory.collectAsStateWithLifecycle()
    val reviewBooks by viewModel.reviewBooks.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val keepAliveStatus by viewModel.keepAliveStatus.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val manualDialog by viewModel.manualDialog.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var currentTab by rememberSaveable { mutableStateOf(AppTab.ROUND) }
    var addTab by rememberSaveable { mutableStateOf(AddTab.SEARCH) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var batchInput by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surface,
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    )
                )
            )
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                ) {
                    AppTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = { Text(tab.iconText, fontWeight = FontWeight.Bold) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            },
        ) { innerPadding ->
            when (currentTab) {
                AppTab.ROUND -> CurrentRoundScreen(
                    modifier = Modifier.padding(innerPadding),
                    dashboard = currentRoundDashboard,
                    reviewBooks = reviewBooks,
                    settings = settings,
                    overlayGranted = keepAliveStatus.overlayGranted,
                    notificationGranted = keepAliveStatus.notificationGranted,
                    onArchiveCurrentRound = viewModel::archiveCurrentRoundAndStartNewRound,
                    onToggleReminder = { enabled ->
                        when {
                            !enabled -> viewModel.setReminderEnabled(false)
                            !keepAliveStatus.overlayGranted -> onRequestOverlayPermission()
                            !keepAliveStatus.notificationGranted -> onRequestNotificationPermission()
                            else -> viewModel.setReminderEnabled(true)
                        }
                    },
                    onOpenSettings = { currentTab = AppTab.SETTINGS },
                    onOpenReview = { currentTab = AppTab.REVIEW },
                )

                AppTab.ADD -> AddScreen(
                    modifier = Modifier.padding(innerPadding),
                    addTab = addTab,
                    onAddTabChange = { addTab = it },
                    searchQuery = searchQuery,
                    onSearchQueryChange = {
                        searchQuery = it
                        viewModel.updateSearchQuery(it)
                    },
                    searchResults = searchResults,
                    isBusy = isBusy,
                    onAddExistingWord = viewModel::addExistingWord,
                    onGenerateWord = { viewModel.generateWordFromQuery(searchQuery) },
                    batchInput = batchInput,
                    onBatchInputChange = { batchInput = it },
                    onImportBatch = { viewModel.importBatchWords(batchInput) },
                )

                AppTab.REVIEW -> ReviewBooksScreen(
                    modifier = Modifier.padding(innerPadding),
                    reviewBooks = reviewBooks,
                    questionsPerSession = settings.questionsPerSession,
                    onStartReview = { type, wordIds -> viewModel.startReviewBook(type, wordIds) },
                    onAddWrongQuestionWord = viewModel::addExistingWord,
                )

                AppTab.HISTORY -> HistoryScreen(
                    modifier = Modifier.padding(innerPadding),
                    roundHistory = roundHistory,
                )

                AppTab.SETTINGS -> SettingsScreen(
                    modifier = Modifier.padding(innerPadding),
                    settings = settings,
                    keepAliveStatus = keepAliveStatus,
                    onSaveConfig = viewModel::saveAiConfig,
                    onSaveReminderConfig = viewModel::saveReminderConfig,
                    onSaveHistoricalReviewConfig = viewModel::saveHistoricalReviewConfig,
                    onOpenOverlaySettings = onOpenOverlaySettings,
                    onOpenNotificationSettings = onOpenNotificationSettings,
                    onOpenAppDetailsSettings = onOpenAppDetailsSettings,
                    onRequestIgnoreBatteryOptimizations = onRequestIgnoreBatteryOptimizations,
                    onOpenBatteryOptimizationSettings = onOpenBatteryOptimizationSettings,
                )
            }
        }
    }

    manualDialog?.let { dialog ->
        ManualMeaningDialog(
            dialog = dialog,
            onSave = { viewModel.saveManualMeaning(dialog.word, it) },
            onSkip = viewModel::skipManualMeaning,
        )
    }
}

@Composable
private fun CurrentRoundScreen(
    modifier: Modifier = Modifier,
    dashboard: CurrentRoundDashboard,
    reviewBooks: ReviewBooksDashboard,
    settings: AppSettings,
    overlayGranted: Boolean,
    notificationGranted: Boolean,
    onArchiveCurrentRound: () -> Unit,
    onToggleReminder: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenReview: () -> Unit,
) {
    var showClearDialog by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(30.dp),
                color = Color.Transparent,
                tonalElevation = 0.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(30.dp))
                        .background(
                            brush = Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.secondary,
                                    MaterialTheme.colorScheme.tertiary,
                                )
                            )
                        )
                        .padding(24.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "当前轮次的记忆节奏",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.88f),
                        )
                        Text(
                            text = if (dashboard.totalWords == 0) {
                                "先加一点词，手机就会按你设置的节奏开始提问。"
                            } else {
                                "单词已经在排队，接下来会按你设置的间隔提醒。"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Text(
                            text = "当前轮次：${formatRoundLabel(settings.activeRoundKey)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.82f),
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MetricCard("本轮单词", dashboard.totalWords.toString(), Modifier.weight(1f))
                MetricCard("已答题", dashboard.answeredCount.toString(), Modifier.weight(1f))
                MetricCard("正确率", "${(dashboard.correctRate * 100).toInt()}%", Modifier.weight(1f))
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                ),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("悬浮提醒", style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (settings.reminderEnabled) {
                                    "服务已开启，满足条件时每 ${settings.reminderIntervalMinutes} 分钟问一轮，每轮 ${settings.questionsPerSession} 题"
                                } else {
                                    "关闭中，打开后会在解锁亮屏时按设定节奏出题"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.reminderEnabled,
                            onCheckedChange = onToggleReminder,
                        )
                    }

                    StatusBadgeRow(
                        label = "悬浮窗",
                        value = if (overlayGranted) "已允许" else "未允许",
                        healthy = overlayGranted,
                    )
                    StatusBadgeRow(
                        label = "通知",
                        value = if (notificationGranted) "已允许" else "未允许",
                        healthy = notificationGranted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = onOpenSettings) {
                            Text("去设置页调整提醒和 AI")
                        }
                        if (dashboard.words.isNotEmpty()) {
                            OutlinedButton(onClick = { showClearDialog = true }) {
                                Text("归档并开始新一轮")
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                ),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("薄弱词入口", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "错词本 ${reviewBooks.wrongWords.size} 个，模糊词本 ${reviewBooks.fuzzyWords.size} 个，错题本 ${reviewBooks.wrongQuestions.size} 个词。可以进复习页集中回看并开始专项复习。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onOpenReview,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("打开复习页和错题本")
                    }
                }
            }
        }

        if (dashboard.words.isEmpty()) {
            item {
                EmptyCard(
                    title = "这一轮还没有单词",
                    text = "去“添加”页搜词，或者一口气贴进一批单词。加进去后，系统就会按你设置的节奏抽问你。",
                )
            }
        } else {
            items(dashboard.words) { word ->
                CurrentRoundWordCardView(word)
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("结束当前这一轮？") },
            text = {
                Text("这会把当前轮次里的单词完整归档到历史记录里，并立刻开始新的空轮次。")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearDialog = false
                        onArchiveCurrentRound()
                    }
                ) {
                    Text("确认开始新一轮")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("取消")
                }
            },
            shape = RoundedCornerShape(28.dp),
        )
    }
}

@Composable
private fun AddScreen(
    modifier: Modifier = Modifier,
    addTab: AddTab,
    onAddTabChange: (AddTab) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searchResults: List<WordEntry>,
    isBusy: Boolean,
    onAddExistingWord: (Long) -> Unit,
    onGenerateWord: () -> Unit,
    batchInput: String,
    onBatchInputChange: (String) -> Unit,
    onImportBatch: () -> Unit,
) {
    val exactMatch = searchResults.any { it.word.equals(searchQuery.trim(), ignoreCase = true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AddTab.entries.forEach { tab ->
                FilterChip(
                    selected = addTab == tab,
                    onClick = { onAddTabChange(tab) },
                    label = { Text(tab.label) },
                )
            }
        }

        if (addTab == AddTab.SEARCH) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("输入英文单词") },
                supportingText = { Text("先搜 CET4 和你自己的词库，找不到再走 AI") },
                singleLine = true,
            )

            if (searchQuery.isNotBlank() && !exactMatch) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f)
                    ),
                    shape = RoundedCornerShape(24.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "词库里还没有“${searchQuery.trim()}”",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "可以直接调用 AI 生成词性和中文释义，然后加入当前这一轮。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = onGenerateWord,
                            enabled = !isBusy,
                        ) {
                            Text("生成词性释义并加入本轮")
                        }
                    }
                }
            }

            if (searchResults.isEmpty()) {
                EmptyCard(
                    title = "开始搜词吧",
                    text = "支持前缀和包含匹配，搜到就能一键加入当前轮次。",
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(searchResults) { item ->
                        SearchResultCard(item = item, onAdd = { onAddExistingWord(item.id) })
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    OutlinedTextField(
                        value = batchInput,
                        onValueChange = onBatchInputChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 220.dp, max = 320.dp),
                        label = { Text("批量导入内容") },
                        supportingText = { Text("推荐直接粘贴 Excel 三列或四列：单词<Tab>词性<Tab>中文释义<Tab>联想记忆") },
                        minLines = 10,
                        maxLines = 14,
                    )
                }
                item {
                    Button(
                        onClick = onImportBatch,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("解析并批量加入")
                    }
                }
                item {
                    EmptyCard(
                        title = "推荐导入格式",
                        text = "1 列：word\n2 列：word<Tab>中文释义1;中文释义2\n3 列：word<Tab>词性<Tab>中文释义1;中文释义2\n4 列：word<Tab>词性<Tab>中文释义1;中文释义2<Tab>联想记忆\n也支持手打竖线：word | n./v. | 跳跃；剧增 | （联想：发音像“立扑”）",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    EmptyCard(
                        title = "导入逻辑",
                        text = "带释义的行会直接入库并加入当前轮次；如果还带第 4 列联想记忆，也会一起存下来，并在答对答错后的弹窗里显示。只有单词的行会先查现有词库，再尝试 AI 生成，失败后再请你手动补。",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewBooksScreen(
    modifier: Modifier = Modifier,
    reviewBooks: ReviewBooksDashboard,
    questionsPerSession: Int,
    onStartReview: (ReviewBookType, Set<Long>?) -> Unit,
    onAddWrongQuestionWord: (Long) -> Unit,
) {
    var selectedShelfName by rememberSaveable { mutableStateOf(ReviewShelf.WRONG_WORDS.name) }
    var selectedWrongQuestionWordId by rememberSaveable { mutableStateOf<Long?>(null) }
    var reviewSearchQuery by rememberSaveable { mutableStateOf("") }
    var reviewSortName by rememberSaveable { mutableStateOf(ReviewSortOption.RECENT_WRONG.name) }
    var questionModeFilterName by rememberSaveable { mutableStateOf(QuestionModeFilter.ALL.name) }
    val selectedShelf = ReviewShelf.valueOf(selectedShelfName)
    val selectedWrongQuestionWord = reviewBooks.wrongQuestions
        .firstOrNull { it.wordId == selectedWrongQuestionWordId }
    val reviewSort = ReviewSortOption.valueOf(reviewSortName)
    val questionModeFilter = QuestionModeFilter.valueOf(questionModeFilterName)
    val filteredWrongWords = reviewBooks.wrongWords
        .filter { it.matchesSearchQuery(reviewSearchQuery) }
        .sortedWith(reviewBookWordComparator(reviewSort))
    val filteredFuzzyWords = reviewBooks.fuzzyWords
        .filter { it.matchesSearchQuery(reviewSearchQuery) }
        .sortedWith(reviewBookWordComparator(reviewSort))
    val filteredWrongQuestions = reviewBooks.wrongQuestions
        .filter { it.matchesSearchQuery(reviewSearchQuery) }
        .filter { questionModeFilter.matches(it) }
        .sortedWith(wrongQuestionBookComparator(reviewSort))
    val columns = when (selectedShelf) {
        ReviewShelf.WRONG_QUESTIONS -> GridCells.Fixed(2)
        ReviewShelf.WRONG_WORDS, ReviewShelf.FUZZY_WORDS -> GridCells.Adaptive(minSize = 280.dp)
    }

    LazyVerticalGrid(
        columns = columns,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            ReviewOverviewCard(
                reviewBooks = reviewBooks,
                questionsPerSession = questionsPerSession,
            )
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(ReviewShelf.entries) { shelf ->
                    val count = shelf.count(reviewBooks)
                    FilterChip(
                        selected = selectedShelf == shelf,
                        onClick = { selectedShelfName = shelf.name },
                        label = { Text("${shelf.label} $count") },
                    )
                }
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            ReviewSearchFilterCard(
                shelf = selectedShelf,
                searchQuery = reviewSearchQuery,
                onSearchQueryChange = { reviewSearchQuery = it },
                sort = reviewSort,
                onSortChange = { reviewSortName = it.name },
                questionModeFilter = questionModeFilter,
                onQuestionModeFilterChange = { questionModeFilterName = it.name },
            )
        }

        when (selectedShelf) {
            ReviewShelf.WRONG_WORDS -> {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ReviewSectionHeaderCard(
                        title = selectedShelf.title,
                        subtitle = selectedShelf.subtitle,
                        countLabel = filteredCountLabel(
                            filteredCount = filteredWrongWords.size,
                            totalCount = reviewBooks.wrongWords.size,
                            unit = "个词",
                        ),
                        actionLabel = "开始错词专项（$questionsPerSession 题）",
                        actionEnabled = filteredWrongWords.isNotEmpty(),
                        onAction = {
                            onStartReview(
                                ReviewBookType.WRONG,
                                filteredWrongWords.mapTo(linkedSetOf()) { it.wordId },
                            )
                        },
                    )
                }

                if (filteredWrongWords.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyCard(
                            title = if (reviewBooks.wrongWords.isEmpty()) selectedShelf.emptyTitle else "没有匹配的错词",
                            text = if (reviewBooks.wrongWords.isEmpty()) {
                                selectedShelf.emptyText
                            } else {
                                "换个关键词或排序方式试试。"
                            },
                        )
                    }
                } else {
                    gridItems(
                        items = filteredWrongWords,
                        key = { it.wordId },
                    ) { word ->
                        ReviewBookWordCard(word)
                    }
                }
            }

            ReviewShelf.FUZZY_WORDS -> {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ReviewSectionHeaderCard(
                        title = selectedShelf.title,
                        subtitle = selectedShelf.subtitle,
                        countLabel = filteredCountLabel(
                            filteredCount = filteredFuzzyWords.size,
                            totalCount = reviewBooks.fuzzyWords.size,
                            unit = "个词",
                        ),
                        actionLabel = "开始模糊专项（$questionsPerSession 题）",
                        actionEnabled = filteredFuzzyWords.isNotEmpty(),
                        onAction = {
                            onStartReview(
                                ReviewBookType.FUZZY,
                                filteredFuzzyWords.mapTo(linkedSetOf()) { it.wordId },
                            )
                        },
                    )
                }

                if (filteredFuzzyWords.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyCard(
                            title = if (reviewBooks.fuzzyWords.isEmpty()) selectedShelf.emptyTitle else "没有匹配的模糊词",
                            text = if (reviewBooks.fuzzyWords.isEmpty()) {
                                selectedShelf.emptyText
                            } else {
                                "换个关键词或排序方式试试。"
                            },
                        )
                    }
                } else {
                    gridItems(
                        items = filteredFuzzyWords,
                        key = { it.wordId },
                    ) { word ->
                        ReviewBookWordCard(word)
                    }
                }
            }

            ReviewShelf.WRONG_QUESTIONS -> {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ReviewSectionHeaderCard(
                        title = selectedShelf.title,
                        subtitle = selectedShelf.subtitle,
                        countLabel = filteredCountLabel(
                            filteredCount = filteredWrongQuestions.size,
                            totalCount = reviewBooks.wrongQuestions.size,
                            unit = "个词",
                        ),
                    )
                }

                if (filteredWrongQuestions.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyCard(
                            title = if (reviewBooks.wrongQuestions.isEmpty()) selectedShelf.emptyTitle else "没有匹配的错题词",
                            text = if (reviewBooks.wrongQuestions.isEmpty()) {
                                selectedShelf.emptyText
                            } else {
                                "试试清空搜索，或者切换题型筛选。"
                            },
                        )
                    }
                } else {
                    gridItems(
                        items = filteredWrongQuestions,
                        key = { it.wordId },
                    ) { entry ->
                        WrongQuestionBookCard(
                            entry = entry,
                            onOpen = { selectedWrongQuestionWordId = entry.wordId },
                        )
                    }
                }
            }
        }
    }

    selectedWrongQuestionWord?.let { word ->
        WrongQuestionWordDialog(
            word = word,
            onDismiss = { selectedWrongQuestionWordId = null },
            onAddWord = {
                onAddWrongQuestionWord(word.wordId)
                selectedWrongQuestionWordId = null
            },
        )
    }
}

@Composable
private fun ReviewSearchFilterCard(
    shelf: ReviewShelf,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    sort: ReviewSortOption,
    onSortChange: (ReviewSortOption) -> Unit,
    questionModeFilter: QuestionModeFilter,
    onQuestionModeFilterChange: (QuestionModeFilter) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(
                        when (shelf) {
                            ReviewShelf.WRONG_QUESTIONS -> "搜索单词、释义或错题内容"
                            else -> "搜索单词或释义"
                        }
                    )
                },
                singleLine = true,
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(ReviewSortOption.entries) { option ->
                    FilterChip(
                        selected = sort == option,
                        onClick = { onSortChange(option) },
                        label = { Text(option.label) },
                    )
                }
            }

            if (shelf == ReviewShelf.WRONG_QUESTIONS) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(QuestionModeFilter.entries) { filter ->
                        FilterChip(
                            selected = questionModeFilter == filter,
                            onClick = { onQuestionModeFilterChange(filter) },
                            label = { Text(filter.label) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewOverviewCard(
    reviewBooks: ReviewBooksDashboard,
    questionsPerSession: Int,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "把薄弱内容拆开看，会舒服很多",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "先选一个区域再往下看，不再把错词、模糊词和错题全堆成一大页。专项复习会按当前设置一次出 $questionsPerSession 题。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    ReviewCountCard(
                        title = "错词本",
                        value = reviewBooks.wrongWords.size.toString(),
                        modifier = Modifier.width(118.dp),
                    )
                }
                item {
                    ReviewCountCard(
                        title = "模糊词本",
                        value = reviewBooks.fuzzyWords.size.toString(),
                        modifier = Modifier.width(118.dp),
                    )
                }
                item {
                    ReviewCountCard(
                        title = "错题本",
                        value = reviewBooks.wrongQuestions.size.toString(),
                        modifier = Modifier.width(118.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewCountCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun ReviewSectionHeaderCard(
    title: String,
    subtitle: String,
    countLabel: String,
    actionLabel: String? = null,
    actionEnabled: Boolean = false,
    onAction: (() -> Unit)? = null,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
                ) {
                    Text(
                        text = countLabel,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            if (actionLabel != null && onAction != null) {
                Button(
                    onClick = onAction,
                    enabled = actionEnabled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(actionLabel)
                }
            } else {
                Text(
                    text = "点开单词看详情，也可以把对应单词加回当前轮次再练。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ReviewBookWordCard(word: ReviewBookWord) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = word.word,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Serif,
                        )
                        if (word.partOfSpeech.isNotBlank()) {
                            PartOfSpeechBadge(word.partOfSpeech)
                        }
                    }
                    Text(
                        text = word.primaryDefinitionZh,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                MemoryStrengthBadge(word.memoryStrength)
            }

            Text(
                text = word.definitionsZh.joinToString(" / "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                InlineMetric("完全不会", word.wrongCount.toString())
                InlineMetric("易混", word.fuzzyCount.toString())
                InlineMetric("熟悉", word.correctCount.toString())
            }

            Text(
                text = "最近出现：${formatDateTime(word.lastAskedAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WrongQuestionBookCard(
    entry: WrongQuestionBookWord,
    onOpen: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = entry.word,
                style = MaterialTheme.typography.titleLarge,
                fontFamily = FontFamily.Serif,
            )
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f),
            ) {
                Text(
                    text = "错了 ${entry.wrongCount} 次",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun WrongQuestionWordDialog(
    word: WrongQuestionBookWord,
    onDismiss: () -> Unit,
    onAddWord: () -> Unit,
) {
    val scrollState = rememberScrollState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = word.word,
                        style = MaterialTheme.typography.headlineSmall,
                        fontFamily = FontFamily.Serif,
                    )
                    if (word.partOfSpeech.isNotBlank()) {
                        PartOfSpeechBadge(word.partOfSpeech)
                    }
                }
                Text(
                    text = word.primaryDefinitionZh,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (word.definitionsZh.isNotEmpty()) {
                    Text(
                        text = word.definitionsZh.joinToString(" / "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResultBadge(word.latestResult)
                    MemoryStrengthBadge(word.latestMemoryStrength)
                }
                Text(
                    text = "累计答错 ${word.wrongCount} 次 · 最近答错 ${formatDateTime(word.lastWrongAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                word.details.forEach { detail ->
                    WrongQuestionDetailCard(detail)
                }
            }
        },
        confirmButton = {
            Button(onClick = onAddWord) {
                Text("加入当前轮次")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
        shape = RoundedCornerShape(28.dp),
    )
}

@Composable
private fun WrongQuestionDetailCard(
    detail: WrongQuestionDetail,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = quizModeLabel(detail.mode),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f),
                ) {
                    Text(
                        text = "错了 ${detail.wrongCount} 次",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ResultBadge(detail.latestResult)
                MemoryStrengthBadge(detail.latestMemoryStrength)
            }
            Text(
                text = "最近答错 ${formatDateTime(detail.lastWrongAt)} · 最近作答 ${formatDateTime(detail.latestAskedAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ReviewDetailBlock(
                label = "题面",
                content = detail.prompt,
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.76f),
            )
            ReviewDetailBlock(
                label = "正确答案",
                content = detail.correctAnswer,
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f),
            )
            ReviewDetailBlock(
                label = "上次错答",
                content = detail.lastWrongAnswer ?: "未记录",
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f),
            )
        }
    }
}

@Composable
private fun ReviewDetailBlock(
    label: String,
    content: String,
    containerColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = content,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private fun filteredCountLabel(filteredCount: Int, totalCount: Int, unit: String): String {
    return if (filteredCount == totalCount) {
        "$totalCount $unit"
    } else {
        "$filteredCount / $totalCount $unit"
    }
}

private fun ReviewBookWord.matchesSearchQuery(rawQuery: String): Boolean {
    val query = rawQuery.trim()
    if (query.isBlank()) return true
    return word.contains(query, ignoreCase = true) ||
        partOfSpeech.contains(query, ignoreCase = true) ||
        primaryDefinitionZh.contains(query, ignoreCase = true) ||
        definitionsZh.any { it.contains(query, ignoreCase = true) }
}

private fun WrongQuestionBookWord.matchesSearchQuery(rawQuery: String): Boolean {
    val query = rawQuery.trim()
    if (query.isBlank()) return true
    return word.contains(query, ignoreCase = true) ||
        partOfSpeech.contains(query, ignoreCase = true) ||
        primaryDefinitionZh.contains(query, ignoreCase = true) ||
        definitionsZh.any { it.contains(query, ignoreCase = true) } ||
        details.any { detail ->
            detail.prompt.contains(query, ignoreCase = true) ||
                detail.correctAnswer.contains(query, ignoreCase = true) ||
                detail.lastWrongAnswer?.contains(query, ignoreCase = true) == true
        }
}

private fun QuestionModeFilter.matches(word: WrongQuestionBookWord): Boolean = when (this) {
    QuestionModeFilter.ALL -> true
    QuestionModeFilter.EN_TO_ZH -> word.details.any { it.mode == QuizMode.EN_TO_ZH }
    QuestionModeFilter.ZH_TO_EN -> word.details.any { it.mode == QuizMode.ZH_TO_EN }
}

private fun reviewBookWordComparator(sort: ReviewSortOption): Comparator<ReviewBookWord> {
    return when (sort) {
        ReviewSortOption.RECENT_WRONG -> compareByDescending<ReviewBookWord> { it.lastAskedAt }
            .thenByDescending { it.wrongCount }
            .thenBy { it.word }

        ReviewSortOption.WRONG_COUNT -> compareByDescending<ReviewBookWord> { it.wrongCount }
            .thenByDescending { it.lastAskedAt }
            .thenBy { it.word }
    }
}

private fun wrongQuestionBookComparator(sort: ReviewSortOption): Comparator<WrongQuestionBookWord> {
    return when (sort) {
        ReviewSortOption.RECENT_WRONG -> compareByDescending<WrongQuestionBookWord> { it.lastWrongAt }
            .thenByDescending { it.wrongCount }
            .thenBy { it.word }

        ReviewSortOption.WRONG_COUNT -> compareByDescending<WrongQuestionBookWord> { it.wrongCount }
            .thenByDescending { it.lastWrongAt }
            .thenBy { it.word }
    }
}

@Composable
private fun HistoryScreen(
    modifier: Modifier = Modifier,
    roundHistory: List<RoundHistory>,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = "按轮回看你的记忆轨迹",
                style = MaterialTheme.typography.headlineSmall,
            )
        }

        if (roundHistory.isEmpty()) {
            item {
                EmptyCard(
                    title = "还没有历史记录",
                    text = "先开始一轮记词，再回答几轮题，记录页就会开始长出来。",
                )
            }
        } else {
            items(roundHistory) { round ->
                RoundHistoryCard(round = round)
            }
        }
    }
}

@Composable
private fun RoundHistoryCard(round: RoundHistory) {
    var expanded by rememberSaveable(round.roundKey) { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = formatRoundLabel(round.roundKey),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = buildString {
                            append("正确率 ${(round.correctRate * 100).toInt()}%")
                            append(" · 掌握 ${round.masteredCount}")
                            if (round.archivedCount > 0) append(" · 已归档 ${round.archivedCount}")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (round.archivedAt != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            text = "已归档 ${formatTime(round.archivedAt)}",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                InlineMetric("单词", round.totalWords.toString())
                InlineMetric("已答", round.answeredCount.toString())
                InlineMetric("答对", round.correctCount.toString())
                InlineMetric("答错", round.wrongCount.toString())
            }

            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.align(Alignment.End)) {
                Text(if (expanded) "收起明细" else "展开明细")
            }

            if (expanded) {
                HorizontalDivider()
                Text("单词明细", style = MaterialTheme.typography.titleMedium)
                if (round.words.isEmpty()) {
                    Text(
                        text = "这一轮还没有单词明细。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        round.words.forEach { word ->
                            HistoryWordCard(word)
                        }
                    }
                }

                HorizontalDivider()
                Text("答题记录", style = MaterialTheme.typography.titleMedium)
                if (round.quizEntries.isEmpty()) {
                    Text(
                        text = "这一轮还没有答题记录。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        round.quizEntries.forEach { entry ->
                            HistoryQuizEntryRow(entry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryWordCard(word: HistoryWord) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = word.word,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Serif,
                        )
                        if (word.partOfSpeech.isNotBlank()) {
                            PartOfSpeechBadge(word.partOfSpeech)
                        }
                    }
                    Text(
                        text = word.primaryDefinitionZh,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (word.archivedAt != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.78f),
                    ) {
                        Text(
                            text = "已归档",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                } else {
                    StatusChip(word.status)
                }
            }

            Text(
                text = word.definitionsZh.joinToString(" / "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                InlineMetric("来源", addedFromLabel(word.addedFrom))
                InlineMetric("答对", word.correctCount.toString())
                InlineMetric("答错", word.wrongCount.toString())
                InlineMetric("已答", word.answeredCount.toString())
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                InlineMetric("词库", sourceLabel(word.source))
                InlineMetric("最近结果", resultLabel(word.lastResult))
                InlineMetric("记忆强度", memoryStrengthLabel(word.lastMemoryStrength))
                InlineMetric("最后作答", formatOptionalDateTime(word.lastAskedAt))
            }

            if (word.archivedAt != null) {
                Text(
                    text = "归档时间：${formatDateTime(word.archivedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun HistoryQuizEntryRow(entry: HistoryQuizEntry) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = entry.word,
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = FontFamily.Serif,
                        )
                        if (entry.partOfSpeech.isNotBlank()) {
                            PartOfSpeechBadge(entry.partOfSpeech)
                        }
                    }
                    Text(
                        text = formatDateTime(entry.askedAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResultBadge(entry.result)
                    MemoryStrengthBadge(entry.memoryStrength)
                }
            }

            Text(
                text = "题面：${entry.prompt}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "题型：${quizModeLabel(entry.mode)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "正确答案：${entry.correctAnswer}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "你的答案：${entry.selectedAnswer ?: "未作答"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsScreen(
    modifier: Modifier = Modifier,
    settings: AppSettings,
    keepAliveStatus: ReminderKeepAliveStatus,
    onSaveConfig: (String, String, String) -> Unit,
    onSaveReminderConfig: (String, String) -> Unit,
    onSaveHistoricalReviewConfig: (String, String) -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAppDetailsSettings: () -> Unit,
    onRequestIgnoreBatteryOptimizations: () -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit,
) {
    var baseUrl by rememberSaveable { mutableStateOf(settings.openAiBaseUrl) }
    var apiKey by rememberSaveable { mutableStateOf(settings.openAiApiKey) }
    var model by rememberSaveable { mutableStateOf(settings.openAiModel) }
    var reminderIntervalMinutes by rememberSaveable { mutableStateOf(settings.reminderIntervalMinutes.toString()) }
    var questionsPerSession by rememberSaveable { mutableStateOf(settings.questionsPerSession.toString()) }
    var historicalWrongChance by rememberSaveable {
        mutableStateOf(settings.historicalWrongReviewChancePercent.toString())
    }
    var historicalFuzzyChance by rememberSaveable {
        mutableStateOf(settings.historicalFuzzyReviewChancePercent.toString())
    }

    LaunchedEffect(settings.openAiBaseUrl, settings.openAiApiKey, settings.openAiModel) {
        if (baseUrl.isBlank()) baseUrl = settings.openAiBaseUrl
        if (apiKey.isBlank()) apiKey = settings.openAiApiKey
        if (model.isBlank()) model = settings.openAiModel
    }

    LaunchedEffect(settings.reminderIntervalMinutes, settings.questionsPerSession) {
        reminderIntervalMinutes = settings.reminderIntervalMinutes.toString()
        questionsPerSession = settings.questionsPerSession.toString()
    }

    LaunchedEffect(
        settings.historicalWrongReviewChancePercent,
        settings.historicalFuzzyReviewChancePercent,
    ) {
        historicalWrongChance = settings.historicalWrongReviewChancePercent.toString()
        historicalFuzzyChance = settings.historicalFuzzyReviewChancePercent.toString()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
            ),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("提醒节奏", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "当前轮次：${formatRoundLabel(settings.activeRoundKey)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = reminderIntervalMinutes,
                    onValueChange = { reminderIntervalMinutes = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("提醒间隔（分钟）") },
                    supportingText = { Text("支持 1 到 180 分钟，保存后新的倒计时会重新开始") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    value = questionsPerSession,
                    onValueChange = { questionsPerSession = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("每轮题数") },
                    supportingText = { Text("每次提醒会连续问多少题，支持 1 到 20 题") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Button(
                    onClick = { onSaveReminderConfig(reminderIntervalMinutes, questionsPerSession) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("保存提醒设置")
                }
            }
        }

        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f)
            ),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("历史薄弱词权重", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "设置普通出题时，小概率插入历史错词或模糊词的比例。两个值相加不要超过 100。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = historicalWrongChance,
                    onValueChange = { historicalWrongChance = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("历史错词插题概率（%）") },
                    supportingText = { Text("推荐 5 / 10 / 20") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    value = historicalFuzzyChance,
                    onValueChange = { historicalFuzzyChance = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("历史模糊词插题概率（%）") },
                    supportingText = { Text("和上面相加不超过 100") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Button(
                    onClick = { onSaveHistoricalReviewConfig(historicalWrongChance, historicalFuzzyChance) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("保存薄弱词权重")
                }
            }
        }

        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
            ),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("OpenAI 兼容接口", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Base URL") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Model") },
                    singleLine = true,
                )
                Button(
                    onClick = { onSaveConfig(baseUrl, apiKey, model) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("保存 AI 配置")
                }
            }
        }

        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.62f)
            ),
        ) {
            KeepAliveStatusCard(
                status = keepAliveStatus,
                onOpenOverlaySettings = onOpenOverlaySettings,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onOpenAppDetailsSettings = onOpenAppDetailsSettings,
                onRequestIgnoreBatteryOptimizations = onRequestIgnoreBatteryOptimizations,
                onOpenBatteryOptimizationSettings = onOpenBatteryOptimizationSettings,
            )
        }
    }
}

@Composable
private fun KeepAliveStatusCard(
    status: ReminderKeepAliveStatus,
    onOpenOverlaySettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAppDetailsSettings: () -> Unit,
    onRequestIgnoreBatteryOptimizations: () -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit,
) {
    val (title, summary, accentColor) = when (status.readyLevel) {
        ReminderKeepAliveReadyLevel.ready -> Triple(
            if (status.reminderEnabled) "保活状态良好" else "保活条件已就绪",
            if (status.reminderEnabled) {
                "悬浮窗、通知、前台服务和电池白名单都已到位，提醒服务的保活链路是完整的。"
            } else {
                "系统条件已经备好，之后开启提醒时会更稳定。"
            },
            MaterialTheme.colorScheme.primary,
        )

        ReminderKeepAliveReadyLevel.degraded -> Triple(
            "可运行但不稳定",
            when {
                !status.batteryOptimizationIgnored ->
                    "提醒现在还能运行，但省电策略还没放开，系统更容易把服务回收。"
                status.reminderEnabled && !status.serviceRunning ->
                    "提醒开关还是开启的，但常驻服务当前没有跑起来，应用会继续尝试补拉起。"
                !status.reminderEnabled && status.serviceRunning ->
                    "提醒开关已经关闭，但服务状态还没完全收拢，稍后会自动归位。"
                else ->
                    "当前状态不是完全阻塞，但保活链路还没有闭环。"
            },
            MaterialTheme.colorScheme.tertiary,
        )

        ReminderKeepAliveReadyLevel.blocked -> Triple(
            "不可运行",
            when {
                !status.overlayGranted -> "悬浮窗权限缺失时，提醒服务没法稳定常驻，也无法按时弹题。"
                !status.notificationGranted -> "通知权限缺失时，系统不会允许提醒以前台服务方式稳定运行。"
                !status.foregroundServiceAllowed ->
                    "系统当前限制了“特殊用途前台服务”，提醒服务即使开启，也可能无法被重新拉起。"
                else -> "提醒服务当前存在阻塞条件，暂时无法稳定保活。"
            },
            MaterialTheme.colorScheme.error,
        )
    }

    Column(
        modifier = Modifier.padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("保活状态", style = MaterialTheme.typography.titleLarge)
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = accentColor.copy(alpha = 0.12f)
            ),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = accentColor)
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        PermissionRow("悬浮窗权限", status.overlayGranted, onOpenOverlaySettings)
        PermissionRow("通知权限", status.notificationGranted, onOpenNotificationSettings)
        PermissionRow(
            label = "特殊用途前台服务",
            granted = status.foregroundServiceAllowed,
            onClick = onOpenAppDetailsSettings,
            actionLabel = "去检查",
            grantedText = "当前未发现系统限制",
            deniedText = "系统可能限制了该前台服务能力",
        )
        PermissionRow(
            label = "电池优化豁免",
            granted = status.batteryOptimizationIgnored,
            onClick = if (status.batteryOptimizationIgnored) {
                onOpenBatteryOptimizationSettings
            } else {
                onRequestIgnoreBatteryOptimizations
            },
            actionLabel = if (status.batteryOptimizationIgnored) "去设置" else "去申请",
            grantedText = "当前已设为无限制",
            deniedText = "当前仍受省电策略影响",
        )
        StatusRow(
            label = "提醒常驻服务",
            value = when {
                status.serviceRunning -> "当前运行中"
                status.reminderEnabled -> "当前未运行"
                else -> "当前未运行（提醒已关闭）"
            },
            healthy = status.serviceRunning || !status.reminderEnabled,
        )
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
            ),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("额外建议", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "允许自启动、在最近任务里锁定应用，这两项通常也会影响厂商系统的后台回收策略。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "如果系统仍会回收后台，可以把“提醒保活”快捷开关加到通知面板。快捷开关可见时，下拉通知栏会顺手触发一次服务自恢复。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "说明：被系统强行停止（force stop）后，仍然需要重新进入应用；如果只是被厂商后台回收，且快捷开关已经在通知面板可见，下拉通知栏通常也会触发一次补拉起。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ManualMeaningDialog(
    dialog: ManualMeaningDialogState,
    onSave: (String) -> Unit,
    onSkip: () -> Unit,
) {
    var text by rememberSaveable(dialog.word) { mutableStateOf("") }
    val scrollState = rememberScrollState()
    AlertDialog(
        onDismissRequest = {},
        title = { Text("手动补释义") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "单词：${dialog.word}",
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.titleMedium,
                )
                dialog.reason?.let {
                    Text(
                        text = it,
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("中文释义") },
                    supportingText = { Text("支持多行或用分号隔开") },
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(text) }) {
                Text("保存并加入")
            }
        },
        dismissButton = {
            TextButton(onClick = onSkip) {
                Text("跳过这个词")
            }
        },
        shape = RoundedCornerShape(28.dp),
    )
}

@Composable
private fun SearchResultCard(
    item: WordEntry,
    onAdd: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = item.word,
                            style = MaterialTheme.typography.headlineSmall,
                            fontFamily = FontFamily.Serif,
                        )
                        if (item.partOfSpeech.isNotBlank()) {
                            PartOfSpeechBadge(item.partOfSpeech)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = item.primaryDefinitionZh,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                SourceBadge(item.source)
            }
            Text(
                text = item.definitionsZh.joinToString(" / "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onAdd, modifier = Modifier.align(Alignment.End)) {
                Text("加入本轮")
            }
        }
    }
}

@Composable
private fun CurrentRoundWordCardView(word: CurrentRoundWord) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = word.word,
                            style = MaterialTheme.typography.headlineSmall,
                            fontFamily = FontFamily.Serif,
                        )
                        if (word.partOfSpeech.isNotBlank()) {
                            PartOfSpeechBadge(word.partOfSpeech)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = word.primaryDefinitionZh,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                StatusChip(word.status)
            }
            Text(
                text = word.definitionsZh.joinToString(" / "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                InlineMetric("答对", word.correctCount.toString())
                InlineMetric("答错", word.wrongCount.toString())
                InlineMetric("来源", when (word.source) {
                    WordSource.CET4 -> "CET4"
                    WordSource.CUSTOM_AI -> "AI"
                    WordSource.CUSTOM_MANUAL -> "手动"
                })
            }
        }
    }
}

@Composable
private fun PartOfSpeechBadge(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
private fun MetricCard(title: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun EmptyCard(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.48f)
        ),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InlineMetric(label: String, value: String) {
    Text(
        text = "$label $value",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SourceBadge(source: WordSource) {
    val label = when (source) {
        WordSource.CET4 -> "CET4"
        WordSource.CUSTOM_AI -> "AI"
        WordSource.CUSTOM_MANUAL -> "手动"
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun StatusChip(status: LearningStatus) {
    val (label, color) = when (status) {
        LearningStatus.NEW -> "新词" to MaterialTheme.colorScheme.tertiaryContainer
        LearningStatus.LEARNING -> "学习中" to MaterialTheme.colorScheme.secondaryContainer
        LearningStatus.MASTERED -> "已掌握" to MaterialTheme.colorScheme.primaryContainer
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun StatusBadgeRow(label: String, value: String, healthy: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (healthy) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
        ) {
            Text(
                text = value,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun PermissionRow(
    label: String,
    granted: Boolean,
    onClick: () -> Unit,
    actionLabel: String = "去设置",
    grantedText: String = "当前已允许",
    deniedText: String = "当前未允许",
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (granted) grantedText else deniedText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onClick) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun StatusRow(
    label: String,
    value: String,
    healthy: Boolean,
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (healthy) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
        }
    }
}

private fun formatRoundDate(roundKey: String): String {
    return runCatching {
        LocalDate.parse(WordTextNormalizer.roundDate(roundKey))
            .format(DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日"))
    }.getOrDefault(roundKey)
}

private fun formatRoundLabel(roundKey: String): String {
    val dateText = formatRoundDate(roundKey)
    val startedAt = WordTextNormalizer.roundStartedAt(roundKey) ?: return dateText
    return "$dateText · ${formatTime(startedAt)} 开始"
}

private fun formatDateTime(timestamp: Long): String {
    return Instant.ofEpochMilli(timestamp)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("M 月 d 日 HH:mm"))
}

private fun formatTime(timestamp: Long): String {
    return Instant.ofEpochMilli(timestamp)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("HH:mm"))
}

private fun formatOptionalDateTime(timestamp: Long?): String {
    return timestamp?.let(::formatDateTime) ?: "无"
}

private fun sourceLabel(source: WordSource): String = when (source) {
    WordSource.CET4 -> "CET4"
    WordSource.CUSTOM_AI -> "AI"
    WordSource.CUSTOM_MANUAL -> "手动"
}

private fun addedFromLabel(source: AddSource): String = when (source) {
    AddSource.SEARCH -> "搜索"
    AddSource.BULK -> "批量"
    AddSource.AI -> "AI"
}

private fun resultLabel(result: QuizRecordResult?): String = when (result) {
    QuizRecordResult.CORRECT -> "答对"
    QuizRecordResult.WRONG -> "答错"
    QuizRecordResult.FUZZY -> "模糊"
    QuizRecordResult.SNOOZED -> "稍后再问"
    null -> "暂无"
}

private fun memoryStrengthLabel(memoryStrength: MemoryStrength?): String = when (memoryStrength) {
    MemoryStrength.FAMILIAR -> "熟悉"
    MemoryStrength.EASY_CONFUSED -> "易混"
    MemoryStrength.COMPLETELY_FORGOTTEN -> "完全不会"
    MemoryStrength.UNSPECIFIED,
    null -> "暂无"
}

private fun quizModeLabel(mode: QuizMode): String = when (mode) {
    QuizMode.EN_TO_ZH -> "英译中"
    QuizMode.ZH_TO_EN -> "中译英"
}

@Composable
private fun MemoryStrengthBadge(memoryStrength: MemoryStrength) {
    val (label, color) = when (memoryStrength) {
        MemoryStrength.FAMILIAR -> "熟悉" to MaterialTheme.colorScheme.primaryContainer
        MemoryStrength.EASY_CONFUSED -> "易混" to MaterialTheme.colorScheme.tertiaryContainer
        MemoryStrength.COMPLETELY_FORGOTTEN -> "完全不会" to MaterialTheme.colorScheme.errorContainer
        MemoryStrength.UNSPECIFIED -> "未标记" to MaterialTheme.colorScheme.secondaryContainer
    }
    Surface(
        color = color,
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun ResultBadge(result: QuizRecordResult) {
    val (label, color) = when (result) {
        QuizRecordResult.CORRECT -> "答对" to MaterialTheme.colorScheme.primaryContainer
        QuizRecordResult.WRONG -> "答错" to MaterialTheme.colorScheme.errorContainer
        QuizRecordResult.FUZZY -> "模糊" to MaterialTheme.colorScheme.tertiaryContainer
        QuizRecordResult.SNOOZED -> "稍后" to MaterialTheme.colorScheme.secondaryContainer
    }
    Surface(
        color = color,
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

