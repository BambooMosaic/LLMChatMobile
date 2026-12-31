package com.bamboomosaic.llmchat.core.localllm.di

import com.bamboomosaic.llmchat.core.domain.LocalChatRouter
import com.bamboomosaic.llmchat.core.domain.LocalLlmEngine
import com.bamboomosaic.llmchat.core.localllm.DefaultLocalChatRouter
import com.bamboomosaic.llmchat.core.localllm.LocalLlmServiceImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** 62 轮：本地 LLM Hilt 绑定（app 图聚合；桌面端复合构建不引用本模块）。 */
@Module
@InstallIn(SingletonComponent::class)
abstract class LocalLlmModule {

    @Binds
    @Singleton
    abstract fun bindLocalLlmEngine(impl: LocalLlmServiceImpl): LocalLlmEngine

    @Binds
    @Singleton
    abstract fun bindLocalChatRouter(impl: DefaultLocalChatRouter): LocalChatRouter
}
