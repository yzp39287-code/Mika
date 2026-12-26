package com.wangzan101.mika.frontdesk

import android.content.Context
import com.wangzan101.mika.core.agent.RetryingChatModel
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.ModelSession
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.effectiveRoles
import com.wangzan101.mika.settings.fallbackChain
import com.wangzan101.mika.settings.primaryModelFor

/**
 * 前台(纯聊天和干事区)用的模型:按主模型及其备援链构建(语音/通话相关的模型选择已随精简移除)。
 * 主模型都没配时返回 null。一律包一层 [RetryingChatModel]:一时的故障先在同一个模型上重试,再换备援,和任务主循环同一套规则。
 */
fun deskModel(
    context: Context,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val store = ProviderStore.get(context)
    return resolveDeskModel(store, session, mainOverride, mainEffort, effortCap)
}

internal fun resolveDeskModel(
    store: ProviderStore,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val models = resolveDeskModelList(store, session, mainOverride, mainEffort, effortCap)
    return if (models.isEmpty()) null else RetryingChatModel(models)
}

internal fun resolveDeskModelList(
    store: ProviderStore,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): List<ChatModel> {
    // 主模型照旧按全局主模型的档位建;有档位上限时按上限压
    @Suppress("UNUSED_VARIABLE")
    val ownEffort = store.effectiveRoles(effortCap = effortCap).reasoningEffort(ModelRole.Main)
    val primary = store.primaryModelFor(ModelRole.Main, session, mainOverride, mainEffort, effortCap) ?: return emptyList()
    return listOf(primary) + store.fallbackChain(ModelRole.Main, session, mainOverride, mainEffort, effortCap)
}
