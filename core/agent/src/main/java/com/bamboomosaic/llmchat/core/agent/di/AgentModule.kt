package com.bamboomosaic.llmchat.core.agent.di

import android.content.Context
import com.bamboomosaic.llmchat.core.agent.ToolRegistry
import com.bamboomosaic.llmchat.core.agent.tools.ClipboardReadTool
import com.bamboomosaic.llmchat.core.agent.tools.ClipboardWriteTool
import com.bamboomosaic.llmchat.core.agent.tools.CalculatorTool
import com.bamboomosaic.llmchat.core.agent.tools.DateTimeTool
import com.bamboomosaic.llmchat.core.agent.tools.WebReadTool
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 37 轮（Agent 试点）：Agent 模块装配。AgentEngine 用 @Inject 构造（SseClient 由
 * core:data 的 RepositoryModule 提供）；工具注册表需要 Context（剪贴板），显式 @Provides。
 */
@Module
@InstallIn(SingletonComponent::class)
object AgentModule {

    @Provides
    @Singleton
    fun provideToolRegistry(@ApplicationContext context: Context): ToolRegistry = ToolRegistry(
        listOf(
            WebReadTool(),
            CalculatorTool(),
            DateTimeTool(),
            ClipboardReadTool(context),
            ClipboardWriteTool(context),
        ),
    )
}
