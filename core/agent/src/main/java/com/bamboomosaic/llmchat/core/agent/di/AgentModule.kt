package com.bamboomosaic.llmchat.core.agent.di

import android.content.Context
import com.bamboomosaic.llmchat.core.agent.ToolRegistry
import com.bamboomosaic.llmchat.core.agent.tools.AskUserTool
import com.bamboomosaic.llmchat.core.agent.tools.BrowserTool
import com.bamboomosaic.llmchat.core.agent.tools.CreateDocxTool
import com.bamboomosaic.llmchat.core.agent.tools.CreateFileTool
import com.bamboomosaic.llmchat.core.agent.tools.CreateTaskPlanTool
import com.bamboomosaic.llmchat.core.agent.tools.CreateXlsxTool
import com.bamboomosaic.llmchat.core.agent.tools.DeleteAgentModeTool
import com.bamboomosaic.llmchat.core.agent.tools.DeleteFileTool
import com.bamboomosaic.llmchat.core.agent.tools.DownloadFileTool
import com.bamboomosaic.llmchat.core.agent.tools.EditFileTool
import com.bamboomosaic.llmchat.core.agent.tools.ExecSshTool
import com.bamboomosaic.llmchat.core.agent.tools.ExecTermuxTool
import com.bamboomosaic.llmchat.core.agent.tools.ListFilesTool
import com.bamboomosaic.llmchat.core.agent.tools.MarkTaskCompletedTool
import com.bamboomosaic.llmchat.core.agent.tools.ReadFileTool
import com.bamboomosaic.llmchat.core.agent.tools.RunCodeTool
import com.bamboomosaic.llmchat.core.agent.tools.SaveAgentModeTool
import com.bamboomosaic.llmchat.core.agent.tools.SaveSkillTool
import com.bamboomosaic.llmchat.core.agent.tools.SearchTool
import com.bamboomosaic.llmchat.core.agent.tools.SshKnownHostsStore
import com.bamboomosaic.llmchat.core.agent.tools.SvgToPngTool
import com.bamboomosaic.llmchat.core.agent.tools.TaskPlanStore
import com.bamboomosaic.llmchat.core.agent.tools.UpdateTaskStatusTool
import com.bamboomosaic.llmchat.core.agent.tools.WebReadTool
import com.bamboomosaic.llmchat.core.agent.tools.WebSearchTool
import com.bamboomosaic.llmchat.core.agent.tools.WriteFileTool
import com.bamboomosaic.llmchat.core.domain.ChatRepository
import com.bamboomosaic.llmchat.core.domain.ConfigRepository
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import java.io.File
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 37 轮：Agent 模块装配。AgentEngine 用 @Inject 构造（SseClient 由 core:data 的
 * RepositoryModule 提供）；工具注册表显式 @Provides——web_search 需要 ChatRepository
 * （DeepSeek 搜索代理）与 ConfigRepository（取 DeepSeek 配置）。
 */
@Module
@InstallIn(SingletonComponent::class)
object AgentModule {

    @Provides
    @Singleton
    fun provideToolRegistry(
        @ApplicationContext context: Context,
        chatRepository: ChatRepository,
        configRepository: ConfigRepository,
        settingsRepository: SettingsRepository,
    ): ToolRegistry {
        // 51 轮：SSH TOFU 信任锚存储——启动时加载 filesDir/ssh_known_hosts.json；
        // exec_ssh / 设置页「测试连接」（SshProbe）连接时做首连锚定 / 指纹比对拒绝
        SshKnownHostsStore.init(File(context.filesDir, SshKnownHostsStore.DEFAULT_FILE_NAME))
        // 47 轮：save_skill 校验 allowed_tools 需要引用注册表，而它自身又是注册表成员——
        // 构造期直接注入会成环，用 holder 在注册表建好后回填引用（执行期才读取，无时序问题）
        val registryRef = arrayOfNulls<ToolRegistry>(1)
        // 53 轮：任务计划三工具共用同一实例（id 合法性校验与状态推进都走它）
        val taskPlanStore = TaskPlanStore()
        val tools = listOf(
            WebSearchTool(chatRepository, configRepository),
            WebReadTool(),
            // 40 轮：无头 WebView 真实浏览器渲染（SPA/动态页面）——独立 WebView 实例、允许网络
            BrowserTool(context),
            // 38 轮：JS 沙箱执行——构造注入 Application Context（WebView 运行时载体）
            RunCodeTool(context),
            CreateFileTool(),
            WriteFileTool(),
            EditFileTool(),
            ReadFileTool(),
            ListFilesTool(),
            DeleteFileTool(),
            // snapshot.9 轮：工作区全文/文件名搜索（写大项目先搜再改）
            SearchTool(),
            // ===== 45 轮：新增 7 工具（ask_user 提问桥 / 下载 / 远程与本机执行 / Office 文档 / SVG 渲染）=====
            AskUserTool(),
            DownloadFileTool(),
            ExecSshTool(),
            ExecTermuxTool(context),
            CreateDocxTool(),
            CreateXlsxTool(),
            SvgToPngTool(context),
            // ===== 47 轮：DIY 工具——Agent 可自建技能（复用导入技能 filesDir/skills 持久化）与智能体模式 =====
            SaveSkillTool(File(context.filesDir, "skills")) { registryRef[0] },
            // 50 轮：save_agent_mode 校验 allowed_tools 同样需要注册表引用（同款 holder 回填）
            SaveAgentModeTool(settingsRepository) { registryRef[0] },
            // 50 轮：删除自定义模式（与 save_agent_mode 幂等更新配套的自清理出口）
            DeleteAgentModeTool(settingsRepository),
            // ===== 53 轮：任务计划三工具（共享同一 TaskPlanStore，按会话 id 隔离）=====
            // 纯内存显示状态，不入 MUTATING_TOOLS——有重复调用去重缓存反而无害
            // （缓存命中路径同样发 ToolStarted/Finished 事件，协调器记账不受影响）
            CreateTaskPlanTool(taskPlanStore),
            UpdateTaskStatusTool(taskPlanStore),
            MarkTaskCompletedTool(taskPlanStore),
        )
        return ToolRegistry(tools).also { registryRef[0] = it }
    }
}
