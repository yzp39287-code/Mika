package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskPrompt
import com.wangzan101.mika.core.frontdesk.LlmBrain
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.ModelSession
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.settings.ModelChoice

/**
 * 纯聊天区的 brain:和前台共用同一套模型、人格和对话历史,但**永远没有工具**(见 [tools]),
 * 也不挂任务板背景,所以模型只能回答和陪聊,不可能自动派单、开任务或改任务状态。
 * 回复和普通聊天一样落进对话记录;要从对话区交办,只走用户显式点的「交给干事」。
 */
class ChatBrain internal constructor(
    private val inner: DeskBrain,
    /** 这个 brain 暴露给模型的工具:永远为空。 */
    val tools: List<ToolSpec> = emptyList(),
) : DeskBrain by inner

/**
 * 按此刻设置里的模型新造一个纯聊天 brain;没配模型时为 null(发出去时拦下并引导去模型设置)。
 * 每一轮都新造一个,所以设置里换了模型,下一句就用新的。
 */
fun chatBrain(app: MikaApp, conversationId: String, mainOverride: ModelChoice?): ChatBrain? {
    val session = ModelSession.of(conversationId)
    val model = deskModel(app, session, mainOverride, app.conversations.runReasoningEffort(conversationId)) ?: return null
    return chatBrainForModel(model, deskPersona(app))
}

/** 用给定模型造一个纯聊天 brain(测试用假模型,生产走 [chatBrain])。 */
internal fun chatBrainForModel(model: ChatModel, persona: com.wangzan101.mika.core.frontdesk.DeskPersona = com.wangzan101.mika.core.frontdesk.DeskPersona()): ChatBrain {
    val inner = LlmBrain(
        model = model,
        system = DeskPrompt.chat(persona),
        tools = emptyList(),
        // 纯聊天没有任务板背景;任务在跑也看不见,更不因它改口。
        background = null,
        log = { MikaLog.w("MikaChat", it) },
    )
    return ChatBrain(inner, tools = emptyList())
}
