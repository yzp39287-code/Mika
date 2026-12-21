package com.wangzan101.mika.core.model

import com.wangzan101.mika.core.net.jsonObjectOrNull
import com.wangzan101.mika.core.net.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * OpenKodo（第三方中转）的端点与公开模型目录。
 *
 * 主域名统一为 `api.openkodo.ai`：OpenAI 兼容 `https://api.openkodo.ai/v1`、Anthropic 兼容
 * `https://api.openkodo.ai`；公开目录 `https://api.openkodo.ai/api/public/models`。旧域名
 * `api.openkodo.dev` 仅作为备用回退（公开目录与可配置的地址），两套主机都在这里集中管理。
 *
 * 协议不能按模型名猜：只能用公开目录里逐模型的 `provider` / `capabilities` 精确匹配后决定。
 * 账户目录是 OpenAI 兼容的 `GET {OPENAI_BASE}/models`；Anthropic 预设也用同一份账户目录。
 */
object OpenKodo {
    const val API_HOST = "api.openkodo.ai"
    const val FALLBACK_API_HOST = "api.openkodo.dev"

    /** 主地址（Anthropic 兼容根地址）；`https://api.openkodo.ai`。 */
    const val ORIGIN = "https://$API_HOST"
    const val API_ORIGIN = ORIGIN

    /** 备用回退地址（Anthropic 兼容根地址）；`https://api.openkodo.dev`。 */
    const val FALLBACK_ORIGIN = "https://$FALLBACK_API_HOST"
    const val FALLBACK_API_ORIGIN = FALLBACK_ORIGIN

    const val OPENAI_BASE = "$ORIGIN/v1"
    const val ANTHROPIC_BASE = ORIGIN
    const val FALLBACK_OPENAI_BASE = "$FALLBACK_ORIGIN/v1"
    const val FALLBACK_ANTHROPIC_BASE = FALLBACK_ORIGIN

    const val PUBLIC_CATALOG_PATH = "/api/public/models"
    const val PUBLIC_CATALOG_URL = "$ORIGIN$PUBLIC_CATALOG_PATH"
    const val PUBLIC_CATALOG = PUBLIC_CATALOG_URL
    const val FALLBACK_PUBLIC_CATALOG_URL = "$FALLBACK_ORIGIN$PUBLIC_CATALOG_PATH"

    /** 公开目录按主地址、备用地址的顺序尝试；失败时不能当空目录。 */
    val PUBLIC_CATALOG_URLS: List<String> = listOf(PUBLIC_CATALOG_URL, FALLBACK_PUBLIC_CATALOG_URL)

    /**
     * 公开目录地址:OpenKodo 主机按主地址、备用地址的顺序;非 OpenKodo 主机(测试/自定义地址)按该地址的
     * origin 拼 [PUBLIC_CATALOG_PATH],便于用 MockWebServer 走同一套目录路由。
     */
    fun publicCatalogUrlsFor(baseUrl: String): List<String> =
        if (isOpenKodo(baseUrl)) PUBLIC_CATALOG_URLS
        else listOf(originFor(baseUrl).trimEnd('/') + PUBLIC_CATALOG_PATH)

    private val HOSTS = setOf(API_HOST, FALLBACK_API_HOST)

    /** 这个地址是不是 OpenKodo 的主机（主域名或备用域名）；路径不限。 */
    fun isOpenKodo(url: String): Boolean = hostOf(url)?.let { it in HOSTS } == true

    fun hostOf(url: String): String? = url.trim().toHttpUrlOrNull()?.host?.lowercase()

    /**
     * 把 OpenKodo 的任意已知地址归一成 API 根地址（不带 `/v1`）。非 OpenKodo 的主机（测试/自定义地址）
     * 原样去掉结尾 `/v1`，这样 MockWebServer 也能走同一套目录路由。
     */
    fun originFor(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        return when (hostOf(trimmed)) {
            API_HOST -> ORIGIN
            FALLBACK_API_HOST -> FALLBACK_ORIGIN
            else -> trimmed.removeSuffix("/v1")
        }
    }

    /** OpenAI 兼容的账户列模型地址前缀：`{origin}/v1`。Anthropic 预设也用它列账户目录。 */
    fun openAiBaseFor(url: String): String = originFor(url).trimEnd('/') + "/v1"

    /**
     * 按公开目录的 `provider` 与 `capabilities` 选协议（[origin] 是 API 根地址，默认主域名）：
     * - `anthropic` → Anthropic Messages（根地址）；
     * - `openai` 且 capabilities 含 `responses` → OpenAI Responses（`/v1`）；
     * - 其余（`minimax`、`deepseek`、`glm` 等）→ Chat Completions（`/v1`）。
     * provider 缺失/空白时返回 null：不靠模型名或 `owned_by` 猜。
     */
    fun endpointFor(provider: String?, capabilities: Collection<String> = emptyList(), origin: String = ORIGIN): ModelEndpoint? {
        val p = provider?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val root = origin.trim().trimEnd('/')
        val caps = capabilities.map { it.trim().lowercase() }
        return when {
            p == "anthropic" -> ModelEndpoint(ModelProtocol.Messages, root)
            p == "openai" && "responses" in caps -> ModelEndpoint(ModelProtocol.Responses, "$root/v1")
            else -> ModelEndpoint(ModelProtocol.ChatCompletions, "$root/v1")
        }
    }
}

/** 公开目录里的一条模型记录（字段来自 `GET /api/public/models` 的 `models[]`）。 */
internal data class OpenKodoPublicModel(
    val id: String?,
    val code: String?,
    val provider: String?,
    val name: String,
    val capabilities: List<String>?,
    val inputModalities: List<String>?,
    val contextTokens: Int?,
    val maxOutputTokens: Int?,
    val reasoningEfforts: List<String>?,
    val reasoningSupported: Boolean?,
    val kind: String?,
    val isActive: Boolean,
    val comingSoon: Boolean,
) {
    /** 能作为聊天模型上架：启用中、不是即将上线、kind 是 chat（缺省按 chat 看）。 */
    val eligible: Boolean
        get() = isActive && !comingSoon && (kind.isNullOrBlank() || kind.equals("chat", ignoreCase = true))

    fun endpoint(origin: String): ModelEndpoint? =
        if (eligible) OpenKodo.endpointFor(provider, capabilities.orEmpty(), origin) else null
}

/**
 * OpenKodo 的目录驱动列模型：
 * 1. 账户目录 `GET {OPENAI_BASE}/models`（Bearer Key；Anthropic 预设同样走它）；
 * 2. 公开目录 `GET /api/public/models`（无 Key；缓存 10 分钟；主地址失败时试备用地址）；
 * 3. 只按 `code == account.id` 或 `id == account.id` 精确匹配；不按前缀/子串/模型名猜厂商；
 * 4. 匹配到的按 `provider`/`capabilities` 选协议并合并能力；公开目录失败或匹配不到时保留账户模型，
 *    `endpoint = null`、`catalogUnmatched = true`，运行时按所选预设的协议/地址发送；
 * 5. 公开目录明确标明未激活、即将上线或不是对话模型的条目不列出来（请求也发不通）。
 */
class OpenKodoCatalog(
    private val http: OkHttpClient,
    /** 公开目录地址;null 时按账户地址推断(OpenKodo 主机用主/备地址,测试地址用它自己的 origin)。 */
    private val publicCatalogUrls: List<String>? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = OpenKodoCatalog.PUBLIC_CATALOG_TTL_MS,
) {
    /** 单个显式公开目录地址(测试/自定义)的便捷构造;其余参数同主构造。 */
    constructor(
        http: OkHttpClient,
        publicCatalogUrl: String,
        now: () -> Long = System::currentTimeMillis,
        ttlMs: Long = OpenKodoCatalog.PUBLIC_CATALOG_TTL_MS,
    ) : this(http, listOf(publicCatalogUrl), now, ttlMs)

    private data class Cached(val at: Long, val models: List<OpenKodoPublicModel>)

    private val mutex = Mutex()
    @Volatile private var cache: Cached? = null
    private val json = Json { ignoreUnknownKeys = true }
    private val accountCatalog = ModelCatalog(http)

    /**
     * 列账户可用模型并附上目录路由。账户目录失败原样返回失败；公开目录失败/匹配失败不算列模型失败。
     * [baseUrl] 是用户所选预设的地址（OpenAI 预设的 `…/v1` 或 Anthropic 预设的根地址），
     * 两者都用 `{origin}/v1/models` 列账户目录。
     */
    suspend fun list(baseUrl: String, apiKey: String?, headers: Map<String, String> = emptyMap()): ModelListResult {
        val account = accountCatalog.openAiCompat(OpenKodo.openAiBaseFor(baseUrl), apiKey, headers)
        if (account !is ModelListResult.Ok) return account
        if (account.models.isEmpty()) return account
        val public = publicModels(baseUrl)
        if (public == null) {
            // 公开目录拉取失败:保留账户模型,不附端点;运行时按预设协议发,界面标「未匹配公开目录」。
            return ModelListResult.Ok(account.models.map { it.copy(endpoint = null, catalogUnmatched = true, unsupportedApis = emptyList()) })
        }
        val byCode = HashMap<String, OpenKodoPublicModel>()
        val byId = HashMap<String, OpenKodoPublicModel>()
        public.forEach { m ->
            m.code?.takeIf { it.isNotBlank() }?.let { byCode.putIfAbsent(it, m) }
            m.id?.takeIf { it.isNotBlank() }?.let { byId.putIfAbsent(it, m) }
        }
        val origin = OpenKodo.originFor(baseUrl)
        val models = account.models.mapNotNull { m ->
            val hit = byCode[m.id] ?: byId[m.id]
            when {
                hit == null -> m.copy(endpoint = null, catalogUnmatched = true, unsupportedApis = emptyList())
                !hit.eligible -> null
                else -> hit.merge(m, origin)
            }
        }
        return ModelListResult.Ok(models)
    }

    /** [list] 的别名(便于按“列模型”命名调用)。 */
    suspend fun listModels(baseUrl: String, apiKey: String?, headers: Map<String, String> = emptyMap()): ModelListResult =
        list(baseUrl, apiKey, headers)

    /** 公开目录（带缓存）；失败返回 null，不当作空目录。 */
    internal suspend fun publicModels(baseUrl: String? = null): List<OpenKodoPublicModel>? {
        val t = now()
        cache?.takeIf { t - it.at in 0 until ttlMs }?.let { return it.models }
        return mutex.withLock {
            val t2 = now()
            cache?.takeIf { t2 - it.at in 0 until ttlMs }?.let { return@withLock it.models }
            val fetched = fetchPublic(baseUrl)
            if (fetched != null) cache = Cached(t2, fetched)
            fetched
        }
    }

    private suspend fun fetchPublic(baseUrl: String?): List<OpenKodoPublicModel>? {
        val urls = publicCatalogUrls ?: baseUrl?.let { OpenKodo.publicCatalogUrlsFor(it) } ?: OpenKodo.PUBLIC_CATALOG_URLS
        for (url in urls) {
            val httpUrl = url.trim().toHttpUrlOrNull() ?: continue
            try {
                val raw = HttpSupport.execute(http, Request.Builder().url(httpUrl).get().build())
                if (raw.status !in 200..299) continue
                val root = json.jsonObjectOrNull(raw.body) ?: continue
                val models = parsePublicModels(root) ?: continue
                return models
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 主地址网络/解析失败时试备用地址;都失败由调用方当作目录不可用。
            }
        }
        return null
    }

    private fun parsePublicModels(root: JsonObject): List<OpenKodoPublicModel>? {
        val array = root["models"] as? JsonArray ?: return null
        return array.mapNotNull { (it as? JsonObject)?.let(::parsePublicModel) }
    }

    /** 能力列表:公开目录是字符串数组;也容错对象写法(`{"tools":true}` / `{"tools":{"supported":true}}`)。 */
    private fun capabilitiesOf(o: JsonObject): List<String>? {
        val array = o["capabilities"] as? JsonArray
        if (array != null) {
            return array.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull?.trim()?.takeIf { c -> c.isNotEmpty() } }
        }
        val obj = o["capabilities"] as? JsonObject ?: return null
        val enabled = obj.mapNotNull { (k, v) ->
            val on = when (v) {
                is JsonPrimitive -> v.booleanOrNull == true
                is JsonObject -> (v["supported"] as? JsonPrimitive)?.booleanOrNull == true
                else -> false
            }
            if (on) k.trim().lowercase().takeIf { it.isNotEmpty() } else null
        }
        return enabled.distinct()
    }

    private fun parsePublicModel(o: JsonObject): OpenKodoPublicModel? {
        val code = o.str("code")?.trim()?.takeIf { it.isNotEmpty() }
        val id = o.str("id")?.trim()?.takeIf { it.isNotEmpty() }
        if (code == null && id == null) return null
        val caps = capabilitiesOf(o)
        val arch = o["architecture"] as? JsonObject
        val modalities = (arch?.get("input_modalities") as? JsonArray)?.mapNotNull {
            (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull?.trim()?.takeIf { m -> m.isNotEmpty() }
        }
        return OpenKodoPublicModel(
            id = id,
            code = code,
            provider = o.str("provider")?.trim()?.takeIf { it.isNotEmpty() },
            name = o.str("name").orEmpty(),
            capabilities = caps,
            inputModalities = modalities,
            contextTokens = intOf(o, "context_window") ?: intOf(o, "context_length") ?: intOf(o, "max_context_length"),
            maxOutputTokens = intOf(o, "max_output") ?: intOf(o, "max_output_tokens"),
            reasoningEfforts = reasoningEfforts(o),
            reasoningSupported = (o["reasoning"] as? JsonObject)?.bool("supported") ?: o.bool("supports_reasoning"),
            kind = o.str("kind")?.trim()?.takeIf { it.isNotEmpty() },
            isActive = o.bool("is_active") ?: true,
            comingSoon = o.bool("coming_soon") ?: false,
        )
    }

    private fun reasoningEfforts(o: JsonObject): List<String>? {
        val array = (o["reasoning_efforts"] as? JsonArray)
            ?: ((o["reasoning"] as? JsonObject)?.get("efforts") as? JsonArray)
            ?: return null
        return array.mapNotNull { level ->
            (((level as? JsonObject)?.get("effort") ?: level) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()
    }

    private fun OpenKodoPublicModel.merge(account: ListedModel, origin: String): ListedModel {
        val capSet = capabilities?.map { it.trim().lowercase() }?.toSet()
        val target = endpoint(origin)
        return account.copy(
            displayName = name.ifBlank { account.displayName },
            toolCalls = capSet?.let { "tools" in it } ?: account.toolCalls,
            vision = inputModalities?.let { mods -> mods.any { it.equals("image", ignoreCase = true) || it.lowercase().startsWith("image/") } }
                ?: capSet?.let { "vision" in it } ?: account.vision,
            contextTokens = contextTokens ?: account.contextTokens,
            maxOutputTokens = maxOutputTokens ?: account.maxOutputTokens,
            reasoning = reasoningSupported ?: reasoningEfforts?.let { it.isNotEmpty() } ?: account.reasoning,
            reasoningEfforts = reasoningEfforts ?: account.reasoningEfforts,
            endpoint = target,
            unsupportedApis = emptyList(),
            chat = true,
            catalogUnmatched = target == null,
        )
    }

    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull

    private fun intOf(o: JsonObject, k: String): Int? = (o[k] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }

    companion object {
        /** 公开目录缓存 10 分钟。 */
        const val PUBLIC_CATALOG_TTL_MS: Long = 10 * 60_000L
    }
}
