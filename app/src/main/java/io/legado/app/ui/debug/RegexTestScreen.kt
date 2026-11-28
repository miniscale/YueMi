/**
 * 正则表达式测试工具界面 - Jetpack Compose实现
 * 
 * 功能说明：
 * 测试正则表达式匹配效果，支持：
 * - 输入正则表达式模式
 * - 输入待匹配文本
 * - 设置匹配选项（忽略大小写、多行模式、点匹配换行）
 * - 实时预览：输入时自动执行匹配
 * - 替换预览：显示替换后的文本效果
 * - 显示匹配结果（完整匹配、分组信息、位置详情）
 * - 高亮显示匹配内容
 * - 状态提示（成功/错误）
 * 
 * 界面结构：
 * - 正则表达式输入区（含选项复选框）
 * - 替换文本输入区
 * - 待匹配文本输入区
 * - 操作按钮（测试、清空）
 * - 状态提示区
 * - 匹配结果显示区
 * - 高亮显示区
 * - 替换预览区
 * 
 * 架构说明：
 * - 数据类 MatchResultData：封装单个匹配结果
 * - 数据类 TestResult：封装完整测试结果
 * - 函数 evaluateRegexTest：有界匹配与替换预览逻辑
 * - Composable RegexTestScreen：主界面
 * - Composable StatusCard：状态提示卡片
 * - Composable MatchInfoCard：匹配详情卡片
 * - Composable HighlightCard：高亮显示卡片
 * - Composable ReplacePreviewCard：替换预览卡片
 */
package io.legado.app.ui.debug

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.utils.sendToClip
import io.legado.app.utils.toastOnUi
import java.util.regex.PatternSyntaxException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

private const val REGEX_PREVIEW_DEBOUNCE_MS = 300L

// Reference identity allows repeated explicit tests of the same immutable input snapshot.
private class ManualRegexTest(val request: RegexTestRequest)

/**
 * 测试结果数据类
 * 
 * 封装完整的测试结果，包含状态信息、匹配数据、高亮文本等
 * 
 * @property success 是否匹配成功
 * @property message 状态消息（成功/错误描述）
 * @property matchCount 匹配数量
 * @property matches 所有匹配项列表
 * @property highlightedText 带高亮样式的文本，用于显示匹配位置
 * @property replacedText 替换后的文本，仅当有替换文本时存在
 * @property matchInfo 匹配详情文本，包含位置索引信息
 */
private data class TestResult(
    val success: Boolean,
    val message: String,
    val matchCount: Int = 0,
    val matches: List<MatchResultData> = emptyList(),
    val highlightedText: AnnotatedString? = null,
    val replacedText: String? = null,
    val matchInfo: String? = null,
    val running: Boolean = false
)

/**
 * 正则表达式测试界面
 * 
 * 主界面 Composable，负责：
 * - 状态管理和用户交互
 * - 实时预览逻辑
 * - 布局渲染和组件组合
 * 
 * @param onBackClick 返回按钮点击回调
 * @param initialPattern 初始正则表达式，从外部传入时预填充
 * @param initialReplacement 初始替换文本，从外部传入时预填充
 * @param initialIsRegex 初始是否使用正则模式，从外部传入时预设
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegexTestScreen(
    onBackClick: () -> Unit,
    initialPattern: String = "",
    initialReplacement: String = "",
    initialIsRegex: Boolean = true
) {
    val context = LocalContext.current
    // A native find() may outlive this screen; the worker must not retain its Activity.
    val appContext = context.applicationContext
    
    var pattern by remember { mutableStateOf(initialPattern) }         // 正则表达式
    var input by remember { mutableStateOf("") }                       // 待匹配文本
    var replacement by remember { mutableStateOf(initialReplacement) } // 替换文本
    
    // 正则选项状态
    var ignoreCase by remember { mutableStateOf(false) }  // 忽略大小写
    var multiline by remember { mutableStateOf(false) }   // 多行模式
    var dotAll by remember { mutableStateOf(false) }      // 点匹配换行
    var useRegex by remember { mutableStateOf(initialIsRegex) }  // 是否使用正则
    var realtimePreview by remember { mutableStateOf(true) }     // 实时预览开关
    
    // 测试结果状态
    var testResult by remember { mutableStateOf<TestResult?>(null) }
    
    var manualTest by remember { mutableStateOf<ManualRegexTest?>(null) }
    val request = RegexTestRequest(input, pattern, replacement, useRegex, ignoreCase, multiline, dotAll)

    // Both manual and automatic tests use one immutable snapshot and the same cancellable effect.
    LaunchedEffect(request, realtimePreview, manualTest) {
        testResult = null
        val automatic = realtimePreview
        val explicit = manualTest
        val submitted = if (automatic) {
            request
        } else {
            explicit?.request?.takeIf { it == request } ?: return@LaunchedEffect
        }
        fun isCurrentSubmission(): Boolean =
            automatic == realtimePreview && explicit === manualTest && submitted == RegexTestRequest(
                input, pattern, replacement, useRegex, ignoreCase, multiline, dotAll
            )
        if (submitted.pattern.isEmpty() || submitted.input.isEmpty()) return@LaunchedEffect
        if (automatic) {
            delay(REGEX_PREVIEW_DEBOUNCE_MS)
            if (!isCurrentSubmission()) return@LaunchedEffect
            if (submitted.useRegex && submitted.pattern.length <= MAX_DEBUG_REGEX_PATTERN &&
                requiresExplicitRegexTest(submitted.pattern)
            ) {
                testResult = TestResult(
                    success = false,
                    message = "检测到嵌套重复量词，已暂停自动预览。请关闭实时预览后点击测试；复杂正则可能长时间占用后台。"
                )
                return@LaunchedEffect
            }
        }
        testResult = TestResult(
            success = false,
            message = "正在等待或执行测试；复杂正则可能耗时较长，关闭页面也无法强制终止原生匹配。",
            running = true
        )
        val result = sharedRegexTestExecutor.execute { checkCancellation ->
            performRegexTest(appContext, submitted, checkCancellation)
        }
        currentCoroutineContext().ensureActive()
        // Input events can precede the recomposition that cancels this effect.
        if (isCurrentSubmission()) testResult = result
    }

    // ========== 界面布局 ==========
    AppScaffold(
        topBar = {
            AppPageTopBar(
                title = stringResource(R.string.debug_regex_test),
                onBackClick = onBackClick
            )
        }
    ) { paddingValues ->
        // 主内容区域：可滚动列布局
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ========== 正则表达式输入卡片 ==========
            Card(
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    // 标题行：包含实时预览开关
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.debug_regex_pattern),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        // 实时预览开关
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.realtime_preview),
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Switch(
                                checked = realtimePreview,
                                onCheckedChange = { realtimePreview = it; manualTest = null },
                                modifier = Modifier.height(24.dp)
                            )
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    // 正则表达式输入框
                    OutlinedTextField(
                        value = pattern,
                        onValueChange = { pattern = it; manualTest = null },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp),
                        placeholder = { Text(stringResource(R.string.debug_regex_pattern_hint)) }
                    )
                    
                    Spacer(modifier = Modifier.height(12.dp))
                    
                    // 使用正则表达式选项
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = useRegex,
                                onCheckedChange = { useRegex = it; manualTest = null }
                            )
                            Text(
                                text = stringResource(R.string.use_regex),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    
                    // 正则选项（仅在使用正则时显示）
                    if (useRegex) {
                        Spacer(modifier = Modifier.height(8.dp))
                        
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            // 忽略大小写
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = ignoreCase,
                                    onCheckedChange = { ignoreCase = it; manualTest = null }
                                )
                                Text(
                                    text = stringResource(R.string.debug_regex_ignore_case),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            
                            // 多行模式
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = multiline,
                                    onCheckedChange = { multiline = it; manualTest = null }
                                )
                                Text(
                                    text = stringResource(R.string.debug_regex_multiline),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            
                            // 点匹配换行
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = dotAll,
                                    onCheckedChange = { dotAll = it; manualTest = null }
                                )
                                Text(
                                    text = stringResource(R.string.debug_regex_dot_all),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }

            // ========== 替换文本输入卡片 ==========
            Card(
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.replace_to),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    OutlinedTextField(
                        value = replacement,
                        onValueChange = { replacement = it; manualTest = null },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp),
                        placeholder = { Text(stringResource(R.string.replace_to)) }
                    )
                }
            }

            // ========== 待匹配文本输入卡片 ==========
            Card(
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.debug_input),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it; manualTest = null },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 100.dp),
                        placeholder = { Text(stringResource(R.string.debug_input_hint)) }
                    )
                }
            }

            // ========== 操作按钮（仅非实时预览模式显示） ==========
            if (!realtimePreview) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 测试按钮
                    Button(
                        onClick = {
                            if (pattern.isEmpty()) {
                                context.toastOnUi(R.string.debug_pattern_empty)
                                return@Button
                            }
                            if (input.isEmpty()) {
                                context.toastOnUi(R.string.input_is_empty)
                                return@Button
                            }
                            manualTest = ManualRegexTest(request)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.debug_test))
                    }
                    
                    // 清空按钮
                    OutlinedButton(
                        onClick = {
                            pattern = ""
                            input = ""
                            replacement = ""
                            testResult = null
                            manualTest = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Clear, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.clear))
                    }
                }
            }

            // ========== 结果显示区域 ==========
            testResult?.let { result ->
                // 状态提示卡片
                StatusCard(
                    success = result.success,
                    message = result.message,
                    matchCount = result.matchCount,
                    running = result.running
                )
                
                // 匹配详情卡片（仅成功时显示）
                if (result.success && result.matchInfo != null) {
                    MatchInfoCard(
                        matchInfo = result.matchInfo,
                        onCopy = { context.sendToClip(result.matchInfo) }
                    )
                }
                
                // 高亮显示卡片
                result.highlightedText?.let { highlighted ->
                    HighlightCard(
                        highlightedText = highlighted
                    )
                }
                
                // 替换预览卡片（仅当有替换文本时显示）
                result.replacedText?.let { replaced ->
                    ReplacePreviewCard(
                        replacedText = replaced,
                        onCopy = { context.sendToClip(replaced) }
                    )
                }
            }
        }
    }
}

/** Builds all bounded display data on the executor's worker, never on the UI thread. */
private fun performRegexTest(
    context: Context,
    request: RegexTestRequest,
    checkCancellation: () -> Unit
): TestResult {
    if (request.input.isEmpty()) {
        return TestResult(false, context.getString(R.string.debug_input_hint))
    }
    if (request.pattern.isEmpty()) {
        return TestResult(false, context.getString(R.string.pattern_empty))
    }
    try {
        val evaluation = evaluateRegexTest(request, checkCancellation)
        val matches = evaluation.matches
        if (matches.isEmpty()) {
            return TestResult(false, context.getString(R.string.no_match_found))
        }
        val highlightColor = Color(0x40FFEB3B)
        val highlightedText = buildAnnotatedString {
            var lastIndex = 0
            // Matcher.find and literal indexOf already return ordered, non-overlapping positions.
            for (match in matches) {
                checkCancellation()
                append(request.input.substring(lastIndex, match.start))
                withStyle(SpanStyle(background = highlightColor)) { append(match.value) }
                lastIndex = match.end
            }
            append(request.input.substring(lastIndex))
        }
        val matchInfo = buildString {
            append(context.getString(R.string.match_times, matches.size))
            matches.take(10).forEachIndexed { index, match ->
                checkCancellation()
                append("\n").append(
                    context.getString(R.string.match_position, index + 1, match.start, match.end)
                )
            }
            if (matches.size > 10) {
                append("\n...").append(context.getString(R.string.more_matches, matches.size - 10))
            }
        }
        checkCancellation()
        return TestResult(
            success = true,
            message = context.getString(R.string.regex_valid_match_success),
            matchCount = matches.size,
            matches = matches,
            highlightedText = highlightedText,
            replacedText = evaluation.replacedText,
            matchInfo = matchInfo
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: PatternSyntaxException) {
        return TestResult(false, context.getString(R.string.regex_syntax_error, error.localizedMessage))
    } catch (error: IllegalArgumentException) {
        return TestResult(false, error.message ?: context.getString(R.string.no_match_found))
    }
}

/**
 * 状态提示卡片
 * 
 * 显示匹配状态（成功/失败），包含图标和消息
 * 
 * @param success 是否成功
 * @param message 状态消息
 * @param matchCount 匹配数量
 * @param containerColor 容器背景色
 */
@Composable
private fun StatusCard(
    success: Boolean,
    message: String,
    matchCount: Int,
    running: Boolean = false
) {
    // 根据状态选择颜色和图标
    val backgroundColor = if (running) {
        MaterialTheme.colorScheme.surfaceVariant
    } else if (success) {
        Color(0xFF4CAF50).copy(alpha = 0.15f)  // 绿色背景
    } else {
        Color(0xFFF44336).copy(alpha = 0.15f)  // 红色背景
    }
    val iconColor = when {
        running -> MaterialTheme.colorScheme.primary
        success -> Color(0xFF4CAF50)
        else -> Color(0xFFF44336)
    }
    val icon: ImageVector = if (success) Icons.Default.Check else Icons.Default.Error
    
    Surface(
        color = backgroundColor,
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 状态图标
            if (running) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconColor
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            // 状态消息
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = iconColor,
                    fontWeight = FontWeight.Medium
                )
                // 成功时显示匹配数量
                if (success && matchCount > 0) {
                    Text(
                        text = stringResource(R.string.match_count_format, matchCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = iconColor.copy(alpha = 0.8f)
                    )
                }
            }
        }
    }
}

/**
 * 匹配详情卡片
 * 
 * 显示匹配次数和每个匹配的位置索引
 * 
 * @param matchInfo 匹配详情文本
 * @param containerColor 容器背景色
 * @param onCopy 复制按钮点击回调
 */
@Composable
private fun MatchInfoCard(
    matchInfo: String,
    onCopy: () -> Unit
) {
    Card(
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // 标题行：包含复制按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "匹配详情",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onCopy) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "复制")
                }
            }
            
            Spacer(modifier = Modifier.height(8.dp))
            
            // 匹配详情文本
            Text(
                text = matchInfo,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

/**
 * 高亮显示卡片
 * 
 * 显示带高亮标记的匹配文本，匹配部分使用黄色背景
 * 
 * @param highlightedText 带高亮样式的文本
 * @param containerColor 容器背景色
 */
@Composable
private fun HighlightCard(
    highlightedText: AnnotatedString
) {
    Card(
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.debug_highlight),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            
            Spacer(modifier = Modifier.height(8.dp))
            
            // SelectionContainer 使文本可选择
            SelectionContainer {
                Text(
                    text = highlightedText,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.horizontalScroll(rememberScrollState())//横着滚动
                )
            }
        }
    }
}

/**
 * 替换预览卡片
 * 
 * 显示替换后的文本结果
 * 
 * @param replacedText 替换后的文本
 * @param containerColor 容器背景色
 * @param onCopy 复制按钮点击回调
 */
@Composable
private fun ReplacePreviewCard(
    replacedText: String,
    onCopy: () -> Unit
) {
    Card(
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // 标题行：包含复制按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.replace_preview),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onCopy) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "复制")
                }
            }
            
            Spacer(modifier = Modifier.height(8.dp))
            
            // 替换后的文本（可选择）
            SelectionContainer {
                Text(
                    text = replacedText,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.horizontalScroll(rememberScrollState())//横着滚动
                )
            }
        }
    }
}
