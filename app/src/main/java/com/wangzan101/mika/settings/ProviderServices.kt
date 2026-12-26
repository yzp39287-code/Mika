package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.KeyPoolManager
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.ListFailure
import com.wangzan101.mika.core.model.ListedModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelCatalog
import com.wangzan101.mika.core.model.ModelEndpoint
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelListResult
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.ModelSession
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.ThinkingPolicy
import com.wangzan101.mika.core.model.usage.Tariffs
import com.wangzan101.mika.core.model.usage.UsagePurpose
import com.wangzan101.mika.core.model.usage.UsageSource
import com.wangzan101.mika.core.model.usage.metered
import kotlinx.coroutines.CancellationException
import com.wangzan101.mika.settings.ProviderStore.Companion.PROBE_ID
import com.wangzan101.mika.settings.ProviderStore.Companion.PROBE_SYSTEM
import com.wangzan101.mika.settings.ProviderStore.Companion.PROBE_TEXT
import com.wangzan101.mika.settings.ProviderStore.Companion.PROBE_TOOL
import com.wangzan101.mika.settings.ProviderStore.Companion.PROBE_MAX_TOKENS
import com.wangzan101.mika.settings.ProviderStore.Companion.adapterFor
import com.wangzan101.mika.settings.ProviderStore.Companion.get

// 服务商存储:探测与列模型

/** 用 [cfg](已按 [role] 取出的那条配置)建模型,套好计量。[effortOverride] 为组里成员各自的思考档位。 */
internal fun ProviderStore.meteredWith(
    cfg: ProviderConfig, role: ModelRole, session: ModelSession, purpose: UsagePurpose, beforeCall: (UsageSource) -> Unit,
    effortOverride: String? = null,
    useRoleEffort: Boolean = true,
): ChatModel {
    val p = provider(cfg.providerId)
    val listed = listedOf(cfg)
    val effective = ReasoningOptions.effectiveEfforts(cfg, listed)
    val source = UsageSource(cfg.providerId, p?.name ?: cfg.name, cfg.model, purpose,
        tariff = Tariffs.forEndpoint(adapterFor(cfg, listed?.endpoint).second))
    val settings = p?.contextSettings?.get(cfg.model)
    val configured = if (settings == null) cfg.copy(capabilities = cfg.capabilities.copy(
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    )) else cfg.copy(capabilities = cfg.capabilities.copy(
        contextTokens = settings.windowTokens ?: cfg.capabilities.contextTokens,
        compactionTriggerTokens = settings.triggerTokens,
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    ))
    // 所有入口(主模型/轻量/备援/组/旧存档)的档位都在这里过一遍强制思考守卫。
    val rawEffort = if (useRoleEffort) effortOverride ?: _roles.value.reasoningEffort(role) else effortOverride
    val effort = ThinkingPolicy.sanitizeEffort(cfg.model, rawEffort, effective)
    return modelFactory(configured, apiKey(cfg.id), listed?.endpoint, ClientSetup(
        headers(p?.sessionHeader, session), reasoningEffort = effort,
        thinkingTypes = listed?.thinkingTypes, readTimeoutSeconds = settings?.readTimeoutSeconds,
        serviceTier = p?.requestedServiceTier(cfg.model, listed?.endpoint),
        promptCacheKey = session.id, reasoningEfforts = effective,
    )).metered(source, usage, beforeCall = beforeCall)
}

/** Returns a stored Gemini Developer API key (`Kind.Gemini` only). */
fun ProviderStore.geminiDeveloperApiKey(): String? = synchronized(this) { geminiDeveloperKey()?.second }

/**
 * 决策模型没单独填 Key 时借用 Gemini 服务商的密钥池:现取一把、被拒记账换下一把。
 * 借哪一家和 [geminiDeveloperApiKey] 同一处决定;没有可用的 Gemini 服务商为 null。
 */
fun ProviderStore.geminiDeveloperKeyRotation(): ProviderKeyRotation? =
    synchronized(this) { geminiDeveloperKey()?.first }?.let(::keyRotation)

/**
 * 借哪一家 Gemini 服务商的哪把密钥:主模型那家是 Gemini 就用它,否则按顺序找第一家。
 * 存着多把 Key(逗号、分号、换行连起来,设置页和粘贴都可能是这些写法)时只取池里的一把,
 * 不把整串当成一把发出去;没有可用的为 null。
 * 取出来的那一把还要像是真的 Key(没有空格、制表符之类):那是粘贴时没分开的整串,
 * 不能把其中半截当成一把发出去,这一家就不用。
 */
private fun ProviderStore.geminiDeveloperKey(): Pair<String, String>? {
    fun stored(providerId: String): String? =
        providerKeys(providerId).firstOrNull()?.takeIf { key -> key.all { ch -> ch.code in 33..126 } }
    val mainCfg = configFor(ModelRole.Main)
    if (mainCfg?.kind == ProviderConfig.Kind.Gemini) stored(mainCfg.providerId)?.let { return mainCfg.providerId to it }
    return _providers.value.asSequence()
        .filter { it.kind == ProviderConfig.Kind.Gemini }
        .firstNotNullOfOrNull { p -> stored(p.id)?.let { p.id to it } }
}

/**
 * 用户确认测试指定模型后，按真实任务的适配器和请求头建出 [model]，
 * 带一个无参数的工具([PROBE_TOOL])、请它调用;回复限得很短(协议允许的话,见 [buildModel])。
 * 回了工具调用为 [ProbeResult.ToolCalled],只回了话为 [ProbeResult.NoToolCall],请求失败带着服务端的报错原样返回。
 * 不计量:这几个 token 不属于任何用途。会话号用新的,不属于任何对话。超时由调用方管。
 */
suspend fun ProviderStore.probe(
    kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, sessionHeader: String?,
    model: String, endpoint: ModelEndpoint?, caps: Capabilities,
    providerId: String = "",
): ProbeResult {
    val probeKey = apiKey?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() ?: it }
    val cfg = ProviderConfig(PROBE_ID, kind, baseUrl, model, caps.copy(toolCalls = true), providerId = providerId)
    val session = ModelSession.fresh()
    val m = modelFactory(cfg, probeKey, endpoint, ClientSetup(headers(sessionHeader, session), PROBE_MAX_TOKENS, promptCacheKey = session.id))
    return try {
        val reply = m.complete(PROBE_SYSTEM, listOf(Message(Role.User, listOf(Part.Text(PROBE_TEXT)), Author.Mika)), listOf(PROBE_TOOL))
        if (reply.parts.any { it is Part.ToolCall }) ProbeResult.ToolCalled else ProbeResult.NoToolCall
    } catch (e: ModelError) {
        ProbeResult.Failed(e)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ProbeResult.Failed(ModelError.BadResponse(e.message.orEmpty(), e))
    }
}

/** 服务商最近一次列出的这个模型(单独指定的接口、写明的思考方式等);每次建模型时现查,重新列过就用新的。 */
internal fun ProviderStore.listedOf(cfg: ProviderConfig): ListedModel? =
    provider(cfg.providerId)?.models?.firstOrNull { it.id == cfg.model }

/** 列出这个服务商的可用模型(见 [ModelCatalog]);不属于任何对话,声明了会话头的用新的会话号。 */
suspend fun ProviderStore.listModels(kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, sessionHeader: String? = null): ModelListResult {
    val probeKey = apiKey?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() ?: it }
    val listed = modelLister(kind, baseUrl, probeKey, headers(sessionHeader, ModelSession.fresh()))
    // 这家不提供列表、或列出来是空的:用内置的这家模型清单。Key 不对、连不上这类失败照实说,不拿清单盖过去
    val noList = (listed as? ModelListResult.Failed)?.reason == ListFailure.NotSupported || (listed as? ModelListResult.Ok)?.models?.isEmpty() == true
    if (!noList) return listed
    return com.wangzan101.mika.core.model.ModelFacts.listed(baseUrl)?.let { ModelListResult.Ok(it, fromCatalog = true) } ?: listed
}

/** 重新列一个已连接服务商的模型:用存着的 Key;订阅登录用访问令牌(快过期先换新的)。 */
suspend fun ProviderStore.listModels(p: Provider): ModelListResult {
    if (p.kind != ProviderConfig.Kind.ChatGpt && p.kind != ProviderConfig.Kind.Xai) {
        val key = activeApiKey(p.id) ?: providerKeys(p.id).firstOrNull()
        return listModels(p.kind, p.baseUrl, key, p.sessionHeader)
    }
    val token = try {
        if (p.kind == ProviderConfig.Kind.ChatGpt) tokensFor(p.id).get(fresh = false) else accountTokensFor(p.id).get(fresh = false)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: ModelError.SignInExpired) {
        return ModelListResult.Failed(ListFailure.Auth)
    } catch (e: ModelError) {
        return ModelListResult.Failed(if (e is ModelError.Network || e is ModelError.Proxy) ListFailure.of(e) else ListFailure.Server)
    }
    val base = provider(p.id)?.baseUrl ?: p.baseUrl
    return listModels(p.kind, base, token, p.sessionHeader)
}
