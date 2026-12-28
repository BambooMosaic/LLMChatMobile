package com.bamboomosaic.llmchat.feature.chat

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bamboomosaic.llmchat.core.domain.AppLanguage
import com.bamboomosaic.llmchat.core.domain.ChatModes
import com.bamboomosaic.llmchat.core.domain.ModeConfig
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings
import kotlinx.coroutines.launch

/**
 * 模式选择/编辑弹窗（新建对话 与 会话模式修改 共用）。
 * 模式列表为圆角直排单选列表（radio + 标题 + 小白副标题），
 * 角色扮演模式双面板（角色卡表单 / 自由输入），底部按钮按场景区分。
 */
@Composable
fun ModeEditorDialog(
    initialModeId: String,
    initialUserPrompt: String?,
    /** 35 轮：编辑已有会话时已保存的自定义采样参数初值（null=用默认），避免保存时静默覆盖。 */
    initialTemperature: Float? = null,
    initialTopP: Float? = null,
    /** 底部按钮文字：true=创建对话（新建场景），false=确定（编辑场景）。 */
    createMode: Boolean,
    /** 当前应用语言（模式文案三语）。 */
    uiLanguage: com.bamboomosaic.llmchat.core.domain.AppLanguage,
    /** 角色扮演模式：括号描写规则开关当前值。 */
    roleplayParenRule: Boolean = true,
    /** 21 轮：省 Token 档位当前值（省钱模式字符区间随终极档锁定）。 */
    tokenSavingLevel: Int = 0,
    // ===== 37 轮：智能体标签页 =====
    /** 初始落在「智能体」标签（当前会话已是智能体模式时）。 */
    initialAgentTab: Boolean = false,
    /** 41 轮：智能体标签补充提示词是否可编辑（已对话的会话不可改）。 */
    agentPromptEditable: Boolean = true,
    // 56 轮：工作区选择参数已移除——超级菜单（工具栏）提供同款功能，模式编辑器不再保留双入口
    // ===== 47 轮：智能体模式选择器 =====
    /** 当前生效的智能体模式 id（内置 standard/dev/file/max/econ，或 user:<uuid>）。 */
    agentMode: String = "standard",
    /** 用户自定义智能体模式列表（智能体经 save_agent_mode 创建）。 */
    userAgentModes: List<com.bamboomosaic.llmchat.core.domain.UserAgentMode> = emptyList(),
    /** 选择智能体模式（绑定当前会话 + 设为全局默认）。 */
    onSetAgentMode: (String) -> Unit = {},
    // ===== 56 轮：思考预设（选中即时落库）=====
    /**
     * 设置思考预设（VM 按 AgentModes.isBuiltIn 路由：内置 id 写覆盖存储、
     * 用户自定义模式写 UserAgentMode.thinkingPreset 本体）。
     */
    onSetUserModePreset: (modeId: String, presetId: String) -> Unit = { _, _ -> },
    /** 56 轮修复：内置模式思考预设的用户覆盖表（modeId → presetId；无覆盖的 id 不在 map 里）。 */
    presetOverrides: Map<String, String> = emptyMap(),
    // ===== 40 轮：技能二级菜单（勾选即时持久化：绑会话 + 全局默认）=====
    /** 全部可选技能（内置 + 导入合并条目，label/description 已按界面语言取好）。 */
    agentSkillsAll: List<ChatViewModel.SkillEntry> = emptyList(),
    /** 当前多选技能 id 集合。 */
    agentSelectedIds: Set<String> = emptySet(),
    /** 勾选/取消勾选一个技能。 */
    onToggleAgentSkill: (id: String, selected: Boolean) -> Unit = { _, _ -> },
    /** 导入技能（.md）：SAF 所选文件交给调用方解析入库；返回是否成功（就地 Toast）。 */
    onImportAgentSkill: suspend (uri: android.net.Uri) -> Boolean = { false },
    /** 删除导入技能文件（多选集合含该 id 时由 VM 同步移除）。 */
    onDeleteAgentSkill: (id: String) -> Unit = {},
    // ===== 45 轮（snapshot.8）：定时智能体任务 =====
    /** 排定一次性智能体任务（VM 侧负责 WorkManager 排程与 Toast 回执；时间展示由 VM 格式化）。 */
    onScheduleAgentTask: (prompt: String, triggerAtMillis: Long) -> Unit = { _, _ -> },
    /** 括号规则开关变化回调。 */
    onRoleplayParenRuleChange: (Boolean) -> Unit = {},
    onConfirm: (modeId: String, userPrompt: String?, temperature: Float?, topP: Float?, importedMessages: List<ImportedMessage>?) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalAppStrings.current
    var selectedId by remember { mutableStateOf(initialModeId) }
    var dropdownOpen by remember { mutableStateOf(false) }
    // 37 轮：顶部 对话 / 智能体 标签——智能体是独立模式（modeId=agent），不走对话模式列表
    var agentTab by remember { mutableStateOf(initialAgentTab) }
    // ===== 56 轮：思考预设（智能体面板字段；跟随当前生效模式，选中即时经 onSetUserModePreset 落库）=====
    // 60 轮修复：内置模式「模式预设」成为一等可选态——无覆盖 = 正显示「模式预设」（选它=清覆盖，
    // 生效值回退 core ModeDef 内置默认：standard 不注入 / dev·file·econ 简短直接 / max 深度规划）；
    // 此前把该态误显示成内置预设名，自带预设的四个模式永远无法选中/显示「模式预设」（用户实锤 bug）。
    // - 用户模式 = 其 thinkingPreset 字段（57 轮双语义：空白归一「跟随默认」；非共享 id 的
    //   非空文本 = 模式专属预设原文，原样保留为当前值并与 core defFor 同口径）。
    // remember key = agentMode + presetOverrides + userAgentModes——弹窗内切换模式 / 覆盖表
    // 落库回流时选择器自动重算为新模式的当前预设。
    val presetTargetMode = userAgentModes.firstOrNull {
        "user:${it.id}" == agentMode || it.id == agentMode
    }
    val presetModeIsBuiltin = com.bamboomosaic.llmchat.core.agent.skill.AgentModes.isBuiltIn(agentMode)
    val presetInitial = if (presetModeIsBuiltin) {
        presetOverrides[agentMode]?.takeIf { it.isNotBlank() }
            ?: com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets.NONE
    } else {
        // 57 轮：非共享 id 的非空文本 = 模式专属预设，原样保留为当前值（空白归一「跟随默认」）
        presetTargetMode?.thinkingPreset?.trim()?.ifEmpty {
            com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets.NONE
        } ?: com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets.NONE
    }
    var thinkingPresetSel by remember(agentMode, presetOverrides, userAgentModes) {
        mutableStateOf(presetInitial)
    }
    var presetDropdown by remember { mutableStateOf(false) }
    // 42 轮：技能子页面开关（设置窗口二级导航风格——技能行点进去，← 返回）
    var agentSkillPage by remember { mutableStateOf(false) }
    // 45 轮（snapshot.8）：定时任务排程弹窗状态（入口在智能体面板「定时任务」行）
    var showScheduleDialog by remember { mutableStateOf(false) }
    var schedulePrompt by remember { mutableStateOf("") }
    var scheduleDelayIndex by remember { mutableStateOf(0) }
    // 42 轮：已开始对话的智能体会话禁止切回「对话」模式
    val agentModeLocked = !createMode && initialAgentTab && !agentPromptEditable

    // 29 轮：模板库浏览状态——showTemplates=开关；templatePreview=非空时为 Markdown 预览页
    var showTemplates by remember { mutableStateOf(false) }
    var templatePreview by remember { mutableStateOf<PromptTemplateLibrary.Template?>(null) }

    // 两个面板的数据互相隔离：角色卡表单 vs 自由输入
    // 18 轮修复：重开弹窗时从已保存的用户层提示词回显角色卡（保存格式：角色名：X\n角色设定：\nY）
    // 35 轮修正：角色卡解析仅限角色扮演模式——自定义/工作模式下以「角色名：」开头的普通
    // 提示词（占位符明确鼓励保存自由文本）会被误判成卡片，freePrompt 清空后点确定即把
    // 已保存的用户层提示词静默抹掉
    val isRoleplayMode = initialModeId == ModeConfig.ROLEPLAY
    val initialPrompt = initialUserPrompt?.trim().orEmpty()
    val parsedCard = remember(initialPrompt) {
        if (isRoleplayMode) parseRoleCard(initialPrompt) else "" to ""
    }
    val hasSavedCard = parsedCard.first.isNotEmpty() || parsedCard.second.isNotEmpty()
    var cardName by remember { mutableStateOf(parsedCard.first) }
    var cardInfo by remember { mutableStateOf(parsedCard.second) }
    var freePrompt by remember { mutableStateOf(if (isRoleplayMode && hasSavedCard) "" else initialPrompt) }
    var useRoleCard by remember { mutableStateOf(initialPrompt.isEmpty() || (isRoleplayMode && hasSavedCard)) }

    // 35 轮修正：编辑已有会话时以会话已保存的采样参数作初值——原先固定默认 0.6/0.75，
    // 点确定就把自定义参数静默覆盖回默认
    var customTemp by remember {
        mutableStateOf((initialTemperature ?: ChatModes.CUSTOM_DEFAULT_TEMPERATURE).toString())
    }
    var customTopP by remember {
        mutableStateOf((initialTopP ?: ChatModes.CUSTOM_DEFAULT_TOP_P).toString())
    }
    // 19 轮：导入的模式 JSON 中携带的对话记录，确定时一并还原
    var importedMessages by remember { mutableStateOf<List<ImportedMessage>?>(null) }
    // 35 轮修正：导入 JSON 里的括号开关暂存本地、点确定才提交——原先导入即写 DataStore，
    // 用户随后取消弹窗设置也不还原
    var importedParenRule by remember { mutableStateOf<Boolean?>(null) }
    // 21 轮：提问模式 / 省钱模式面板状态（从已保存提示词解析回显）
    val parsedAsk = remember(initialPrompt) { parseAskPrompt(initialPrompt) }
    val parsedSaving = remember(initialPrompt) { parseSavingPrompt(initialPrompt) }
    var askTopic by remember { mutableStateOf(parsedAsk?.first ?: "") }
    var askDetail by remember { mutableStateOf(parsedAsk?.second ?: 1) }
    var savingMaxChars by remember { mutableStateOf(parsedSaving?.first?.toString() ?: "256") }
    var savingExtra by remember { mutableStateOf(parsedSaving?.second ?: "") }

    val selected = ChatModes.find(selectedId, uiLanguage)
    val isRoleplay = selected.modeId == ModeConfig.ROLEPLAY
    val isAsk = selected.modeId == ModeConfig.ASK
    val isSaving = selected.modeId == ModeConfig.SAVING

    // 最终提交的用户提示词：角色卡拼接 / 提问模板 / 省钱模板 / 自由输入
    val effectiveUserPrompt = when {
        isRoleplay && useRoleCard -> {
            val name = cardName.trim()
            val info = cardInfo.trim()
            if (name.isEmpty() && info.isEmpty()) "" else "角色名：$name\n角色设定：\n$info"
        }
        selected.modeId == ModeConfig.ASK -> {
            val t = askTopic.trim()
            if (t.isEmpty()) "" else composeAskPrompt(t, askDetail)
        }
        selected.modeId == ModeConfig.SAVING -> {
            val n = (savingMaxChars.toIntOrNull() ?: 256)
                .coerceIn(16, if (tokenSavingLevel == 4) 64 else 1024)
            composeSavingPrompt(n, savingExtra)
        }
        else -> freePrompt.trim()
    }

    // —— 19 轮：单模式配置导入（导出入口在「模式详情」只读预览弹窗） ——
    val context = LocalContext.current

    /** 解析导入 JSON：合法则还原进编辑器（落为自定义模式），返回是否成功。 */
    fun applyImportPayload(text: String): Boolean {
        val obj = runCatching { org.json.JSONObject(text) }.getOrNull() ?: return false
        if (obj.optString("app") != "llmchat-mode") return false
        selectedId = ModeConfig.CUSTOM
        val up = obj.optString("userPrompt")
        val card = parseRoleCard(up)
        if (card.first.isNotEmpty() || card.second.isNotEmpty()) {
            cardName = card.first
            cardInfo = card.second
            useRoleCard = true
            freePrompt = ""
        } else {
            useRoleCard = false
            freePrompt = up
        }
        if (obj.has("roleplayParenRule")) {
            importedParenRule = obj.optBoolean("roleplayParenRule", roleplayParenRule)
        }
        obj.optString("temperature").toFloatOrNull()?.coerceIn(0f, 2f)?.let { customTemp = it.toString() }
        obj.optString("top_p").toFloatOrNull()?.coerceIn(0f, 1f)?.let { customTopP = it.toString() }
        importedMessages = obj.optJSONArray("conversation")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    add(
                        ImportedMessage(
                            roleName = m.optString("role"),
                            text = m.optString("text"),
                            reasoning = m.optString("reasoning").takeIf { it.isNotEmpty() },
                        ),
                    )
                }
            }
        }
        return true
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            }
        }.getOrNull().orEmpty()
        if (!applyImportPayload(text)) {
            Toast.makeText(context, s.modeImportFailed, Toast.LENGTH_SHORT).show()
        }
    }

    // ===== 40 轮：技能导入（OpenDocument 逻辑从 ChatScreen 搬入超级菜单）——成败就地 Toast =====
    val skillImportScope = rememberCoroutineScope()
    val skillImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        skillImportScope.launch {
            val ok = onImportAgentSkill(uri)
            Toast.makeText(
                context,
                if (ok) s.skillImported else s.skillImportFailed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    // ===== 37 轮：对话 / 智能体 切换标签（胶囊双选）=====
    // 61 轮：标签点击涟漪此前超出胶囊变成方形（clickable 未裁剪）——clip 后再挂 clickable；
    // 两个标签均为导航入口，统一轻滴答触感
    val tabMenuHaptic = rememberTapHaptic(HapticKind.MENU)
    // 61 轮：模式弹窗「创建对话/确定」大按钮——重击触感
    val confirmHaptic = rememberTapHaptic(HapticKind.HEAVY)
    val tabRow: @Composable () -> Unit = {
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (!agentTab) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .alpha(if (agentModeLocked) 0.38f else 1f)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !agentModeLocked) {
                        tabMenuHaptic()
                        agentTab = false
                        agentSkillPage = false
                    },
            ) {
                Text(
                    text = s.agentTabChat,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (!agentTab) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                )
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (agentTab) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        tabMenuHaptic()
                        agentTab = true
                        agentSkillPage = false
                    },
            ) {
                Text(
                    text = s.agentTabAgent,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (agentTab) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                )
            }
        }
    }

    // ===== 37 轮：智能体面板（模式说明 + 工作区选择）=====
    // 注意：保持竖向紧凑——模式弹窗窗口高度有限（~554dp），内容超高会被裁剪且滚动不可靠
    // ===== 47 轮：智能体模式选择下拉状态 =====
    var agentModeDropdown by remember { mutableStateOf(false) }
    // 模式选择行锁定：与补充提示词同口径（已开始对话不可改）
    val agentModeSelectorLocked = !agentPromptEditable
    // 触发框显示的当前模式名：内置走 AgentModes.modeName，用户模式取 UserAgentMode.name
    val currentAgentModeName = if (com.bamboomosaic.llmchat.core.agent.skill.AgentModes.isBuiltIn(agentMode)) {
        com.bamboomosaic.llmchat.core.agent.skill.AgentModes.modeName(agentMode)
    } else {
        userAgentModes.firstOrNull { it.id == agentMode || "user:" + it.id == agentMode }?.name ?: agentMode
    }
    val agentPanel: @Composable () -> Unit = {
        Spacer(Modifier.height(10.dp))
        // ===== 47 轮：「模式」行——照抄 LLM 模式的折叠下拉触发框；已开始对话锁定 =====
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (agentModeSelectorLocked) 0.5f else 1f)
                .clickable(enabled = !agentModeSelectorLocked) { agentModeDropdown = !agentModeDropdown },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = s.agentModeLabel + "：" + currentAgentModeName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (agentModeDropdown) "▾" else "▸",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (agentModeSelectorLocked) {
            Text(
                text = s.agentModeLockedHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        androidx.compose.foundation.layout.BoxWithConstraints {
            val menuWidth = maxWidth
            androidx.compose.material3.DropdownMenu(
                expanded = agentModeDropdown,
                onDismissRequest = { agentModeDropdown = false },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.width(menuWidth),
            ) {
                // 内置 5 模式（radio + 中文名）
                listOf(
                    com.bamboomosaic.llmchat.core.agent.skill.AgentModes.STANDARD,
                    com.bamboomosaic.llmchat.core.agent.skill.AgentModes.DEV,
                    com.bamboomosaic.llmchat.core.agent.skill.AgentModes.FILE,
                    com.bamboomosaic.llmchat.core.agent.skill.AgentModes.MAX,
                    com.bamboomosaic.llmchat.core.agent.skill.AgentModes.ECON,
                ).forEach { id ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.RadioButton(
                                    selected = agentMode == id,
                                    onClick = {
                                        onSetAgentMode(id)
                                        agentModeDropdown = false
                                    },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = MaterialTheme.colorScheme.primary,
                                    ),
                                )
                                Text(
                                    text = com.bamboomosaic.llmchat.core.agent.skill.AgentModes.modeName(id),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        },
                        onClick = {
                            onSetAgentMode(id)
                            agentModeDropdown = false
                        },
                    )
                }
                // 用户自定义模式（radio + name）
                userAgentModes.forEach { mode ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.RadioButton(
                                    selected = agentMode == mode.id || agentMode == "user:" + mode.id,
                                    onClick = {
                                        onSetAgentMode("user:" + mode.id)
                                        agentModeDropdown = false
                                    },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = MaterialTheme.colorScheme.primary,
                                    ),
                                )
                                Text(
                                    text = mode.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        },
                        onClick = {
                            onSetAgentMode("user:" + mode.id)
                            agentModeDropdown = false
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = s.agentModeHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        // 56 轮：工作区选择已从模式编辑器移除——超级菜单（工具栏）里有同款工作区选择，避免双入口
        // ===== 40→42 轮：技能行改为设置窗口 MenuRow 样式入口（文字 + 尾部箭头 ›，点行进入技能子页面）=====
        // 摘要：无选中=「未启用」；1 个=技能名；多个=首个技能名 + 「等 N 项」
        val selectedEntries = agentSelectedIds.mapNotNull { id ->
            agentSkillsAll.firstOrNull { it.id == id }
        }
        val skillSummary = when {
            selectedEntries.isEmpty() -> s.agentSkillNone
            selectedEntries.size == 1 -> selectedEntries.first().label
            else -> selectedEntries.first().label + " " + s.agentSkillMore(selectedEntries.size)
        }
        Spacer(Modifier.height(10.dp))
        val skillRowInteraction = MutableInteractionSource()
        Row(
            modifier = Modifier
                .pressScale(skillRowInteraction, 0.985f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = skillRowInteraction,
                    indication = LocalIndication.current,
                ) { agentSkillPage = true }
                .padding(horizontal = 10.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = s.agentSkillLabel + "：" + skillSummary,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "›",
                style = MaterialTheme.typography.titleLarge,
            )
        }
        // ===== 45 轮（snapshot.8）：定时任务入口行（MenuRow 风格：标题 + 副标题 + 尾部 ›，与技能行同款交互）=====
        Spacer(Modifier.height(10.dp))
        val scheduleRowInteraction = MutableInteractionSource()
        Row(
            modifier = Modifier
                .pressScale(scheduleRowInteraction, 0.985f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = scheduleRowInteraction,
                    indication = LocalIndication.current,
                ) { showScheduleDialog = true }
                .padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = s.scheduleTaskEntry,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = s.scheduleTaskEntryHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "›",
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = freePrompt,
            onValueChange = { freePrompt = it },
            label = { Text(s.modeUserPromptLabel) },
            placeholder = { Text(ChatModes.find(ModeConfig.AGENT, uiLanguage).strings.userPromptPlaceholder) },
            minLines = 2,
            enabled = agentPromptEditable,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!agentPromptEditable) {
            Text(
                text = if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Prompt cannot be changed after conversation starts"
                    else if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.TRADITIONAL_CHINESE) "已開始對話，補充提示詞不可修改"
                    else "已开始对话，补充提示词不可修改",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        // ===== 56 轮：思考预设下拉（照智能体模式选择下拉的触发框+RadioButton 写法；"" = 跟随默认不注入）=====
        // 56 轮修复：菜单项全部可点（内置模式覆盖写覆盖存储、用户模式写 thinkingPreset 字段，
        // 均经 onSetUserModePreset(agentMode, presetId)，VM 已按 isBuiltIn 路由）；
        // 「内置预设不可调」的置灰与提示行已随之移除（modePresetBuiltinHint 字符串 key 保留不删）
        Spacer(Modifier.height(10.dp))
        val presetOptions: List<Pair<String, String>> = listOf(
            com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets.NONE to s.presetFollowDefault,
            com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets.SHORT_DIRECT to s.presetShortDirect,
            com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets.STANDARD to s.presetStandard,
            com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets.DEEP_PLAN to s.presetDeepPlan,
        )
    // 60 轮修复：「模式预设」是一等可选态（= 无覆盖、注入回退内置默认），触发行原样显示
    // 当前选择；不再映射成内置预设名（旧行为导致自带预设的模式选不中「模式预设」）
    val presetSelDisplay = thinkingPresetSel
    val presetSelLabel = thinkingPresetLabel(presetSelDisplay, s)
        androidx.compose.foundation.layout.BoxWithConstraints {
            val menuWidth = maxWidth
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { presetDropdown = !presetDropdown },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = s.modeThinkingPresetLabel + "：" + presetSelLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (presetDropdown) "▾" else "▸",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            androidx.compose.material3.DropdownMenu(
                expanded = presetDropdown,
                onDismissRequest = { presetDropdown = false },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.width(menuWidth),
            ) {
                presetOptions.forEach { (value, label) ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = presetSelDisplay == value,
                                    onClick = {
                                        thinkingPresetSel = value
                                        onSetUserModePreset(agentMode, value)
                                        presetDropdown = false
                                    },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = MaterialTheme.colorScheme.primary,
                                    ),
                                )
                                Text(
                                    text = if (presetSelDisplay == value) "✓ " + label else label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (thinkingPresetSel == value) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                            }
                        },
                        onClick = {
                            thinkingPresetSel = value
                            onSetUserModePreset(agentMode, value)
                            presetDropdown = false
                        },
                    )
                }
            }
        }
    }

    // ===== 42 轮：技能子页面（设置窗口二级页面导航风格：← 返回 + 名称/描述行右侧 CheckBox 多选）=====
    // 勾选即时持久化（onToggleAgentSkill 直写 VM：绑当前会话 + 全局默认）；导入/删除沿用 40 轮回调。
    val agentSkillPageView: @Composable () -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.TextButton(onClick = { agentSkillPage = false }) { Text("←") }
            Text(
                text = s.agentSkillLabel,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(4.dp))
        if (agentSkillsAll.isEmpty()) {
            Text(
                text = s.agentSkillNone,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            agentSkillsAll.forEach { entry ->
                val checked = entry.id in agentSelectedIds
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .clickable { onToggleAgentSkill(entry.id, !checked) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.label,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = entry.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // 导入条目带「删除」按钮（多选集合含该 id 时由 VM 同步移除）
                        if (entry.deletable) {
                            androidx.compose.material3.TextButton(onClick = {
                                onDeleteAgentSkill(entry.id)
                                Toast.makeText(context, s.skillDeleted, Toast.LENGTH_SHORT).show()
                            }) {
                                Text(
                                    text = s.skillDelete,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onToggleAgentSkill(entry.id, it) },
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.TextButton(onClick = {
                skillImportLauncher.launch(arrayOf("text/markdown", "text/plain"))
            }) {
                Text(
                    text = "+ " + s.skillImportButton,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            androidx.compose.material3.TextButton(
                enabled = agentSelectedIds.isNotEmpty(),
                onClick = {
                    // 清空 = 逐项取消（VM 侧 Mutex 串行化写回，最终收敛为空集合）
                    agentSelectedIds.forEach { onToggleAgentSkill(it, false) }
                },
            ) {
                Text(
                    text = s.agentSkillClear,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    // ===== 45 轮（snapshot.8）：定时任务排程弹窗（任务内容 + 三档执行时间胶囊）=====
    // GlassAlertDialog 内容紧凑（两行输入 + 一行胶囊），无超高裁剪问题；嵌套 Dialog 独立成窗口
    fun scheduleTriggerAtMillis(index: Int): Long = when (index) {
        1 -> System.currentTimeMillis() + 3_600_000L
        2 -> java.util.Calendar.getInstance().apply {
            add(java.util.Calendar.DAY_OF_YEAR, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 8)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        else -> System.currentTimeMillis() + 15L * 60_000L
    }

    val scheduleDialog: @Composable () -> Unit = {
        GlassAlertDialog(
            onDismissRequest = { showScheduleDialog = false },
            title = { Text(s.scheduleTaskTitle) },
            text = {
                Column {
                    OutlinedTextField(
                        value = schedulePrompt,
                        onValueChange = { schedulePrompt = it },
                        placeholder = { Text(s.scheduleTaskPromptLabel) },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = s.scheduleTaskTimeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(s.scheduleDelay15m, s.scheduleDelay1h, s.scheduleDelayTomorrow8)
                            .forEachIndexed { index, label ->
                                val picked = scheduleDelayIndex == index
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (picked) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.clickable { scheduleDelayIndex = index },
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (picked) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = schedulePrompt.isNotBlank(),
                    onClick = {
                        onScheduleAgentTask(schedulePrompt.trim(), scheduleTriggerAtMillis(scheduleDelayIndex))
                        showScheduleDialog = false
                        schedulePrompt = ""
                    },
                ) {
                    Text(if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "OK" else "确定")
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showScheduleDialog = false }) {
                    Text(s.cancel)
                }
            },
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        // 30 轮：禁用全屏窗口——blurBehind 模糊只落在窗口（卡片）矩形内，不再全屏雾化
    ) {
        // 27 轮：平板/宽屏两列式——左列模式直排列表（竖屏折叠菜单的展开形态），右列补充上下文/角色卡 + 确认按钮；
        // 窄屏维持原单列折叠交互
        val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
        GlassDialogShell(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .wideDialogMax(760.dp)
                // 37 轮：智能体面板内容更高——wrap-content 窗口对内容施加无限高度约束，
                // 超高内容会被窗口裁剪且内部 verticalScroll 永不触发（实测多轮）；
                // 改用 SettingsDialog 同款固定高度（0.75f）+ 内部滚动，长内容稳定可达
                .fillMaxHeight(0.75f),
                // 30 轮：全屏窗口时代的 padding(16) 已不需要——窗口本身收缩为卡片矩形
        ) {
            // 面板与确认按钮抽成局部 Composable，单列/两列共用同一份实现
            // 29 轮：模板入口改为四个池模式（聊天/办公/写作/开发）都显示，按当前模式加载专属池
            val showTemplateEntry = selected.allowUserPrompt &&
                PromptTemplateLibrary.hasPool(selectedId) &&
                !isAsk && !isSaving && !(isRoleplay && useRoleCard)

            // 29 轮：模板库浏览视图（当前模式的模板列表 → Markdown 全文预览 → 应用填入用户层提示词）
            val templateBrowser: @Composable () -> Unit = {
                val pool = PromptTemplateLibrary.poolFor(selectedId).orEmpty()
                val preview = templatePreview
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.TextButton(onClick = {
                        if (preview != null) templatePreview = null else showTemplates = false
                    }) { Text("←") }
                    Text(
                        text = preview?.title ?: s.promptTemplateLibrary,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (preview == null) {
                    // 列表页：当前模式的专属模板池
                    pool.forEach { tpl ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clickable { templatePreview = tpl },
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Text(tpl.title, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = tpl.markdown.removePrefix("# ${tpl.title}").trim().take(60),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                } else {
                    // 预览页：Markdown 全文渲染，确认后应用（填入用户层提示词输入框）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        MarkdownText(content = preview.markdown, enableHorizontalScroll = false)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.TextButton(onClick = {
                            templatePreview = null
                            showTemplates = false
                        }) { Text(s.cancel) }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                freePrompt = preview.markdown
                                templatePreview = null
                                showTemplates = false
                            },
                        ) { Text(s.save) }
                    }
                }
            }

            val panelsContent: @Composable () -> Unit = {
                // 27 轮：模板库入口行（仅自由输入场景）
                if (showTemplateEntry) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        androidx.compose.material3.TextButton(onClick = {
                            templatePreview = null
                            showTemplates = true
                        }) {
                            Text(s.promptTemplateLibrary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                // 用户层输入：allowUserPrompt=false 的模式（ds_web）整块隐藏
                if (selected.allowUserPrompt) {
                // 角色扮演：双面板切换
                if (isRoleplay) {
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChipCompact(
                            selected = useRoleCard,
                            onClick = { useRoleCard = true },
                            label = if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Use role card" else "使用角色卡",
                        )
                        FilterChipCompact(
                            selected = !useRoleCard,
                            onClick = { useRoleCard = false },
                            label = if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Configure myself" else "我要自己配置",
                        )
                    }
                    // 17 轮：括号描写规则开关（仅角色扮演模式显示，默认开，DataStore 持久化）
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            text = s.roleplayParenLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        HapticSwitch(
                            checked = roleplayParenRule,
                            onCheckedChange = { onRoleplayParenRuleChange(it) },
                        )
                    }
                    if (useRoleCard) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = cardName,
                            onValueChange = { cardName = it },
                            label = { Text(if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Character name" else "角色名") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = cardInfo,
                            onValueChange = { cardInfo = it },
                            label = { Text(if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Character info" else "角色信息") },
                            placeholder = { Text(if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Personality, speaking style, backstory, catchphrases..." else "性格、说话风格、背景故事、口头禅等") },
                            minLines = 8,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = freePrompt,
                            onValueChange = { freePrompt = it },
                            label = { Text(s.modeUserPromptLabel) },
                            placeholder = { Text(selected.localized(uiLanguage).userPromptPlaceholder) },
                            minLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    } else if (isAsk) {
                        // 21 轮：提问模式——主题 + 理由详细程度滑块（不允许自由提示词）
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = askTopic,
                            onValueChange = { askTopic = it },
                            label = { Text(if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Question topic" else "提问主题") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Reasoning detail" else "回答理由详细程度",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        LevelSlider(
                            levels = listOf(
                                if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Off" else "禁用",
                                if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Brief" else "简单",
                                if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Detailed" else "详细",
                            ),
                            selectedIndex = askDetail,
                            onSelect = { askDetail = it },
                        )
                    } else if (isSaving) {
                        // 21 轮：省钱模式——最大输出字符（终极档锁定 16~64）+ 补充信息（≤256 字）
                        val hiLimit = if (tokenSavingLevel == 4) 64 else 1024
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = savingMaxChars,
                            onValueChange = { savingMaxChars = it.filter { c -> c.isDigit() }.take(4) },
                            label = { Text(if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Max output characters (16~$hiLimit)" else "最多输出字符（16~$hiLimit）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = savingExtra,
                            onValueChange = { savingExtra = it.take(256) },
                            label = { Text(if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "Extra info (optional, max 256 chars)" else "补充信息（可选，最多256字）") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = freePrompt,
                            onValueChange = { freePrompt = it },
                            label = { Text(s.modeUserPromptLabel) },
                            placeholder = { Text(selected.localized(uiLanguage).userPromptPlaceholder) },
                            minLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                } // allowUserPrompt 收口

                // 自定义模式：温度 / topP 输入
                if (selected.modeId == ModeConfig.CUSTOM) {
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = customTemp,
                            onValueChange = { customTemp = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text(s.customTemperature) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(
                            value = customTopP,
                            onValueChange = { customTopP = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text(s.customTopP) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            val confirmButton: @Composable () -> Unit = {
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = {
                        confirmHaptic()
                        // 37 轮：智能体标签页确认 = 创建/切换到智能体模式（modeId=agent）
                        // 42 轮：agentModeLocked 兜底，已开始对话的智能体会话绝不提交非 AGENT 的 modeId
                        if (agentTab || agentModeLocked) {
                            onConfirm(
                                ModeConfig.AGENT,
                                freePrompt.trim().takeIf { it.isNotBlank() },
                                null,
                                null,
                                null,
                            )
                            return@Button
                        }
                        // 35 轮修正：采样参数钳制到合法区间——"9"/"99" 原样发给服务端会吃 400
                        val temp = customTemp.toFloatOrNull()?.coerceIn(0f, 2f)
                        val topp = customTopP.toFloatOrNull()?.coerceIn(0f, 1f)
                        // 35 轮修正：导入携带的括号开关在确认时才提交（取消弹窗不落盘）
                        importedParenRule?.let(onRoleplayParenRuleChange)
                        onConfirm(
                            selectedId,
                            effectiveUserPrompt.takeIf { it.isNotBlank() },
                            if (selectedId == ModeConfig.CUSTOM) temp else null,
                            if (selectedId == ModeConfig.CUSTOM) topp else null,
                            importedMessages,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (createMode) s.createConversation else if (uiLanguage == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) "OK" else "确定")
                }
            }

            if (!wide) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                ) {
                    if (showTemplates) {
                        templateBrowser()
                    } else {
                    Text(s.modeSelectTitle, style = MaterialTheme.typography.titleMedium)
                    tabRow()
                    // 19 轮：导入模式配置（含对话记录），还原为自定义模式；仅新建对话场景显示（智能体标签不显示）
                    if (createMode && !agentTab) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            androidx.compose.material3.TextButton(onClick = {
                                importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            }) {
                                Text(s.modeImport, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    if (agentTab) {
                        // 42 轮：技能子页面（设置窗口二级导航）切换动画——对齐 SettingsDialog
                        AnimatedContent(
                            targetState = agentSkillPage,
                            transitionSpec = {
                                val forward = targetState && !initialState
                                val fade = androidx.compose.animation.core.tween<Float>(durationMillis = 120)
                                if (forward) {
                                    (slideInHorizontally { it / 4 } + fadeIn(fade)) togetherWith fadeOut(fade)
                                } else {
                                    (slideInHorizontally { -it / 4 } + fadeIn(fade)) togetherWith fadeOut(fade)
                                }
                            },
                            label = "agentSkillPage",
                        ) { inSkillPage ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (inSkillPage) {
                                    agentSkillPageView()
                                } else {
                                    agentPanel()
                                    confirmButton()
                                }
                            }
                        }
                    } else {
                    Spacer(Modifier.height(12.dp))
                    // 折叠下拉触发框（显示当前选中模式）
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { dropdownOpen = !dropdownOpen },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    modeNameOf(selected, uiLanguage),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = selected.localized(uiLanguage).description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = if (dropdownOpen) "▾" else "▸",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    // 独立弹出菜单（锚定触发框下方，radio + 标题 + 副标题，圆角，宽度与弹窗内容一致）
                    androidx.compose.foundation.layout.BoxWithConstraints {
                        val menuWidth = maxWidth
                        androidx.compose.material3.DropdownMenu(
                            expanded = dropdownOpen,
                            onDismissRequest = { dropdownOpen = false },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.width(menuWidth),
                        ) {
                            // 37 轮：智能体是独立模式，只经「智能体」标签进入，不出现在对话模式列表
                            ChatModes.all.filter { it.modeId != ModeConfig.AGENT }.forEach { mode ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            androidx.compose.material3.RadioButton(
                                                selected = selectedId == mode.modeId,
                                                onClick = {
                                                    tabMenuHaptic()
                                                    selectedId = mode.modeId
                                                },
                                                colors = RadioButtonDefaults.colors(
                                                    selectedColor = MaterialTheme.colorScheme.primary,
                                                ),
                                            )
                                            Column {
                                                Text(
                                                    text = modeNameOf(mode, uiLanguage),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                )
                                                Text(
                                                    text = mode.localized(uiLanguage).description,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        // 61 轮 P2-d：整行主体点击与圆钮同享滴答触感
                                        tabMenuHaptic()
                                        selectedId = mode.modeId
                                        dropdownOpen = false
                                    },
                                )
                            }
                        }
                    }

                    panelsContent()
                    confirmButton()
                    }
                    }
                }
            } else {
                // 27 轮：宽屏两列——左列模式列表（不折叠），右列面板 + 确认
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            s.modeSelectTitle,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        // 导入入口仅新建对话场景显示（与窄屏一致；智能体标签不显示）
                        if (createMode && !agentTab) {
                            androidx.compose.material3.TextButton(onClick = {
                                importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            }) {
                                Text(s.modeImport, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    tabRow()
                    Spacer(Modifier.height(12.dp))
                    if (agentTab) {
                        // 37 轮：智能体标签（宽屏同窄屏——面板 + 确认，包可滚动容器防裁剪）
                        // 42 轮：技能子页面（设置窗口二级导航）切换动画——对齐 SettingsDialog
                        AnimatedContent(
                            targetState = agentSkillPage,
                            transitionSpec = {
                                val forward = targetState && !initialState
                                val fade = androidx.compose.animation.core.tween<Float>(durationMillis = 120)
                                if (forward) {
                                    (slideInHorizontally { it / 4 } + fadeIn(fade)) togetherWith fadeOut(fade)
                                } else {
                                    (slideInHorizontally { -it / 4 } + fadeIn(fade)) togetherWith fadeOut(fade)
                                }
                            },
                            label = "agentSkillPage",
                        ) { inSkillPage ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 460.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                if (inSkillPage) {
                                    agentSkillPageView()
                                } else {
                                    agentPanel()
                                    confirmButton()
                                }
                            }
                        }
                    } else
                    Row(modifier = Modifier.heightIn(max = 440.dp)) {
                        // 左列：全部模式直排（radio + 名称 + 副标题），选中即切换右列面板
                        Column(
                            modifier = Modifier
                                .width(264.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            // 37 轮：智能体是独立模式，只经「智能体」标签进入
                            ChatModes.all.filter { it.modeId != ModeConfig.AGENT }.forEach { mode ->
                                ModeListRow(
                                    selected = selectedId == mode.modeId,
                                    label = modeNameOf(mode, uiLanguage),
                                    description = mode.localized(uiLanguage).description,
                                    onSelect = {
                                        tabMenuHaptic()
                                        selectedId = mode.modeId
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(1.dp)),
                        )
                        Spacer(Modifier.width(12.dp))
                        // 右列：补充上下文 / 角色卡 / 自定义参数 + 确认按钮
                        // 27 轮：模板库浏览时右列整体切换为模板选择
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            if (showTemplates) {
                                templateBrowser()
                            } else {
                                panelsContent()
                                confirmButton()
                            }
                        }
                    }
                }
            }

            // 45 轮（snapshot.8）：定时任务排程弹窗（嵌套 Dialog，浮于模式弹窗之上）
            if (showScheduleDialog) {
                scheduleDialog()
            }
        }
    }
}

/** 紧凑 FilterChip（角色卡面板切换用）。 */
@Composable
private fun FilterChipCompact(selected: Boolean, onClick: () -> Unit, label: String) {
    androidx.compose.material3.FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
    )
}

/** 27 轮：模式显示名（Legacy 标注不推荐；窄屏折叠菜单与宽屏左列共用）。 */
private fun modeNameOf(mode: ModeConfig, uiLanguage: AppLanguage): String =
    mode.localized(uiLanguage).modeName + if (mode.modeId == ModeConfig.LEGACY) {
        if (uiLanguage == AppLanguage.ENGLISH) " (not recommended)" else "（不推荐）"
    } else ""

/**
 * 27 轮：宽屏左列的模式行——竖屏折叠菜单的展开形态（radio + 名称 + 副标题），点整行即选中。
 */
@Composable
private fun ModeListRow(
    selected: Boolean,
    label: String,
    description: String,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onSelect)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = onSelect,
            colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 解析已保存的角色卡文本（保存格式：角色名：X\n角色设定：\nY）。
 * 非该格式（自由输入的历史提示词）返回空对，由调用方回退到自由输入面板。
 */
internal fun parseRoleCard(text: String): Pair<String, String> {
    if (!text.startsWith("角色名：")) return "" to ""
    val namePrefix = "角色名："
    val infoMarker = "角色设定："
    val firstNl = text.indexOf('\n')
    if (firstNl < 0) return text.removePrefix(namePrefix).trim() to ""
    val name = text.substring(namePrefix.length, firstNl).trim()
    val markerIdx = text.indexOf(infoMarker, firstNl)
    val info = if (markerIdx >= 0) text.substring(markerIdx + infoMarker.length).trim() else ""
    return name to info
}

/** 19 轮：导入的模式 JSON 中的一条对话记录（role 取 MessageRole.name）。 */
data class ImportedMessage(
    val roleName: String,
    val text: String,
    val reasoning: String?,
)

/** 21 轮：拼装提问模式的用户层提示词（detail：0 禁用 / 1 简要 / 2 详细）。 */
private fun composeAskPrompt(topic: String, detail: Int): String = when (detail) {
    1 -> "提问主题：$topic\n回答要求：先给答案，并简要说明理由。"
    2 -> "提问主题：$topic\n回答要求：先给答案，再详细展开理由与依据。"
    else -> "提问主题：$topic"
}

/** 21 轮：解析提问模式提示词（非提问格式返回 null）。 */
private fun parseAskPrompt(text: String): Pair<String, Int>? {
    if (!text.startsWith("提问主题：")) return null
    val topic = text.removePrefix("提问主题：").substringBefore('\n').trim()
    val detail = when {
        text.contains("详细展开理由") -> 2
        text.contains("简要说明理由") -> 1
        else -> 0
    }
    return topic to detail
}

/** 21 轮：拼装省钱模式单层提示词模板。22 轮加严措辞（N 同时会成为硬性 max_tokens 上限）。 */
private fun composeSavingPrompt(maxChars: Int, extra: String): String =
    "你最多输出 $maxChars 个字符。这是硬性红线，不是建议：宁可少说、拆成多条，也绝不能超字；" +
        "回答直击要点，不要开场白、客套、免责声明和总结性废话。" +
        (if (extra.isNotBlank()) "\n用户补充：${extra.trim()}" else "")

/** 21 轮：解析省钱模式模板（返回 字符数 to 补充信息；非省钱格式返回 null）。 */
private fun parseSavingPrompt(text: String): Pair<Int, String>? {
    if (!text.startsWith("你最多输出")) return null
    val chars = Regex("\\d+").find(text.substringBefore("个字符"))?.value?.toIntOrNull() ?: return null
    val extra = text.substringAfter("用户补充：", "").trim()
    return chars to extra
}

/**
 * 56 轮：思考预设值 → 触发行界面文案（NONE/空串回落「跟随默认」）。
 * 57 轮双语义：共享 id 显示共享名（现有映射）；非共享 id 的非空文本 = 模式专属预设——
 * 显示「专属 · 前 12 字」摘要（超长截断加省略号）。下拉菜单项不变（跟随默认 + 三共享），
 * 当前值为专属文本时四项均不选中（含「跟随默认」），仅触发行显示专属摘要。
 */
private fun thinkingPresetLabel(
    presetId: String,
    s: com.bamboomosaic.llmchat.feature.chat.i18n.AppStrings,
): String = when {
    presetId == com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets.SHORT_DIRECT -> s.presetShortDirect
    presetId == com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets.STANDARD -> s.presetStandard
    presetId == com.bamboomosaic.llmchat.core.agent.skill.ThinkingPresets.DEEP_PLAN -> s.presetDeepPlan
    presetId.isNotBlank() -> presetPrivateSummary(presetId, s)
    else -> s.presetFollowDefault
}

/** 57 轮：模式专属预设的触发行摘要（「专属 · 」+ 前 12 字，超长截断加省略号）。 */
private fun presetPrivateSummary(text: String, s: com.bamboomosaic.llmchat.feature.chat.i18n.AppStrings): String {
    val trimmed = text.trim()
    val prefix = s.presetPrivatePrefix
    return if (trimmed.length > 12) "$prefix${trimmed.take(12)}…" else "$prefix$trimmed"
}
