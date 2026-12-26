package com.wangzan101.mika.settings

/** 一家服务商能拿来做的事。图片/视频/语音/搜索等能力已随精简移除;保留枚举值供界面筛选使用,实际情况只有 [Chat]。 */
enum class Ability { Chat, Image, Video, Listen, Speak, Realtime, Search }

/**
 * 一家服务商:名字、聊天预设、申请 Key 的页面。界面的「服务商」只认这张表:一家一行。
 * 语音、出图、视频、网页搜索等能力已移除,不再列在这里。
 */
data class Vendor(
    val id: String,
    val name: String,
    val presets: List<String> = emptyList(),
    val keyUrl: String? = null,
) {
    /** 这家能做的事,按 [Ability] 的顺序。 */
    val abilities: List<Ability> get() = if (presets.isNotEmpty()) listOf(Ability.Chat) else emptyList()

    fun can(a: Ability) = a in abilities

    /** 这一样和聊天用的是同一把 Key。 */
    fun sharesKey(a: Ability): Boolean = a == Ability.Chat && presets.isNotEmpty()
}

object Vendors {
    val all: List<Vendor> = listOf(
        Vendor("deepseek", "DeepSeek", presets = listOf("DeepSeek"), keyUrl = "https://platform.deepseek.com/api_keys"),
        Vendor("bailian", "通义千问 · 阿里云百炼", presets = listOf("通义千问", "阿里云百炼 Token Plan"),
            keyUrl = "https://bailian.console.aliyun.com/?tab=model#/api-key"),
        Vendor("ark", "火山方舟", presets = listOf("火山方舟", "火山方舟 Coding Plan", "火山方舟 Agent Plan"),
            keyUrl = "https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey"),
        Vendor("zhipu", "智谱", presets = listOf("智谱", "智谱 Coding Plan"), keyUrl = "https://open.bigmodel.cn/usercenter/proj-mgmt/apikeys"),
        Vendor("kimi", "Kimi", presets = listOf("Kimi"), keyUrl = "https://platform.moonshot.cn/console/api-keys"),
        Vendor("siliconflow", "硅基流动", presets = listOf("硅基流动"), keyUrl = "https://cloud.siliconflow.cn/account/ak"),
        Vendor("minimax", "MiniMax", presets = listOf("MiniMax"), keyUrl = "https://platform.minimaxi.com/user-center/basic-information/interface-key"),
        Vendor("stepfun", "阶跃星辰", presets = listOf("阶跃星辰"), keyUrl = "https://platform.stepfun.com/interface-key"),
        Vendor("hunyuan", "腾讯混元 · 腾讯云", presets = listOf("腾讯混元")),
        Vendor("qianfan", "百度千帆", presets = listOf("百度千帆"), keyUrl = "https://console.bce.baidu.com/iam/#/iam/apikey/list"),
        Vendor("openai", "OpenAI", presets = listOf("OpenAI"), keyUrl = "https://platform.openai.com/api-keys"),
        Vendor("gemini", "Google Gemini", presets = listOf("Gemini"), keyUrl = "https://aistudio.google.com/apikey"),
        Vendor("anthropic", "Anthropic", presets = listOf("Anthropic"), keyUrl = "https://console.anthropic.com/settings/keys"),
        Vendor("xai", "xAI", presets = listOf("xAI"), keyUrl = "https://console.x.ai"),
        Vendor("mistral", "Mistral", presets = listOf("Mistral"), keyUrl = "https://console.mistral.ai/api-keys"),
        Vendor("groq", "Groq", presets = listOf("Groq"), keyUrl = "https://console.groq.com/keys"),
        Vendor("openrouter", "OpenRouter", presets = listOf("OpenRouter"), keyUrl = "https://openrouter.ai/settings/keys"),
        Vendor("opencode", "OpenCode Go", presets = listOf("OpenCode Go")),
        // 第三方中转：同一把 Key 两个端点；UI 默认优先选 OpenAI 兼容(Anthropic 端点近期有用量重复计数反馈)。
        Vendor("openkodo", "OpenKodo", presets = listOf("OpenKodo（OpenAI 兼容）", "OpenKodo（Anthropic 兼容）")),
        Vendor("cloudflare", "Cloudflare Workers AI", presets = listOf("Cloudflare Workers AI")),
    )

    fun byId(id: String?): Vendor? = all.firstOrNull { it.id == id }

    fun byPreset(label: String?): Vendor? = label?.let { l -> all.firstOrNull { l in it.presets } }

    /** 已添加的聊天服务商是哪一家:按地址认出预设。自定义地址(中转、自建)认不出,为 null。 */
    fun of(provider: Provider): Vendor? = byPreset(ProviderPresets.forBaseUrl(provider.baseUrl)?.label)

    /** 能做 [a] 的服务商。 */
    fun offering(a: Ability): List<Vendor> = all.filter { it.can(a) }
}
