package com.wangzan101.mika.core.model

/**
 * 强制思考模型的“禁思考参数”硬守卫。
 *
 * 两类模型永远不允许发送关闭思考的参数：
 * 1. 官方确认强制 adaptive thinking 的 MiniMax 型号（显式白名单，含 `minimax/` 网关前缀，大小写不敏感）；
 * 2. 服务商目录给这个模型声明了非空思考档位、却不含 `none` 的模型：目录没给关闭档位，就不能关。
 *    目录档位应先用官方文档补齐写明的 `none`（如 DeepSeek）再交给这里判断，免得把“文档里能关”的模型误当强制思考。
 *
 * 只做精确匹配，不按前缀/子串猜；新增型号请更新白名单并补测试。适配器层也会调用这里兜底，
 * 所以旧存档、手动构造或将来新入口带进来的 `none` 都不会被发出去。
 */
object ThinkingPolicy {
    /** 官方文档确认的允许档位（按由浅到深）；强制思考的 MiniMax 型号只保留这几档。 */
    val ALLOWED_EFFORTS: List<String> = listOf("low", "medium", "high", "xhigh", "max")

    /** 规范化后的模型 ID 白名单（含 `minimax/` 前缀）。 */
    private val ALWAYS_THINKING_MODELS: Set<String> = setOf(
        "minimax-m4",
        "minimax-m4-highspeed",
        "minimax-m3.1-flash",
    )

    /** 关闭思考的取值：MiniMax 的 2013 报错把 none/off/disabled 都归为“关闭思考”。 */
    private val OFF_VALUES: Set<String> = setOf("none", "off", "disabled", "false", "0", "no")

    private val GATEWAY_PREFIX = "minimax/"

    /** 规范化模型名：trim + 小写。 */
    fun normalize(model: String): String = model.trim().lowercase()

    /** 去掉一个 `minimax/` 网关前缀；不做其它前缀/子串猜测。 */
    private fun canonical(model: String): String {
        val m = normalize(model)
        return if (m.startsWith(GATEWAY_PREFIX)) m.removePrefix(GATEWAY_PREFIX) else m
    }

    /**
     * 这个模型是否强制思考。
     * - [reasoningEfforts] 是“有效目录档位”（已按官方文档补齐 `none` 的声明档位）：非空且不含任何关闭档位时为真。
     *   传 null/空列表时只看静态白名单。
     */
    fun alwaysThinks(model: String, reasoningEfforts: List<String>? = null): Boolean =
        canonical(model) in ALWAYS_THINKING_MODELS || metadataForcesThinking(reasoningEfforts)

    private fun metadataForcesThinking(reasoningEfforts: List<String>?): Boolean {
        val efforts = reasoningEfforts?.map(::normalize)?.filter { it.isNotEmpty() } ?: return false
        return efforts.isNotEmpty() && efforts.none { it in OFF_VALUES }
    }

    /**
     * 这个模型允许发送的档位（保留顺序、去重、剔除关闭档位）；不强制思考的模型返回 null，沿用现有逻辑。
     * 静态白名单始终只给 [ALLOWED_EFFORTS]；其余被目录判为强制思考的模型按目录声明的档位。
     */
    fun allowedEfforts(model: String, reasoningEfforts: List<String>? = null): List<String>? {
        if (canonical(model) in ALWAYS_THINKING_MODELS) return ALLOWED_EFFORTS
        val declared = reasoningEfforts?.map(::normalize)?.filter { it.isNotEmpty() }?.distinct() ?: return null
        if (declared.isEmpty() || declared.any { it in OFF_VALUES }) return null
        return declared
    }

    /**
     * 清洗调用方/旧存档给的档位。
     * - 强制思考模型：允许值保留；关闭档位、不认识的档位一律省略（返回 null），绝不发送“关掉思考”。
     * - 其他模型：原样返回，保留 DeepSeek 的 `none` 等既有能力。
     */
    fun sanitizeEffort(model: String, requested: String?, reasoningEfforts: List<String>? = null): String? {
        if (requested == null) return null
        val raw = requested.trim()
        if (raw.isEmpty()) return null
        val effort = raw.lowercase()
        val whitelist = canonical(model) in ALWAYS_THINKING_MODELS
        if (!whitelist && !metadataForcesThinking(reasoningEfforts)) return requested
        if (effort in OFF_VALUES) return null
        if (whitelist) return effort.takeIf { it in ALLOWED_EFFORTS }
        return effort.takeIf { it in allowedEfforts(model, reasoningEfforts).orEmpty() }
    }

    /** [effort] 是否会被这个模型拦下（关闭思考、不支持的档位）；用于测试/诊断，不用于发送。 */
    fun isBannedEffort(model: String, effort: String?, reasoningEfforts: List<String>? = null): Boolean =
        effort != null && alwaysThinks(model, reasoningEfforts) && sanitizeEffort(model, effort, reasoningEfforts) == null

    /**
     * 服务端 400 的报错内容是否明确是“强制思考、不能关闭”的拒绝（MiniMax 2013 / requires adaptive thinking /
     * thinking.type="disabled" / thinking_budget=0 / enable_thinking=false）。
     * 只认带 `code`/`status_code` 的 2013 或明确的 adaptive 文案，并且 2013 必须真的在说关闭思考或 adaptive；
     * 不因为报错里出现 reasoning 字样就把普通的档位不支持/参数错误误判成强制思考。
     */
    fun isAlwaysThinkingRejection(body: String): Boolean {
        if (body.isBlank()) return false
        if (REQUIRES_ADAPTIVE.containsMatchIn(body)) return true
        if (!ERROR_CODE_2013.containsMatchIn(body)) return false
        val off = THINKING_DISABLED.containsMatchIn(body) || THINKING_DISABLED_JSON.containsMatchIn(body) ||
            REASONING_NONE.containsMatchIn(body) || REASONING_NONE_JSON.containsMatchIn(body) ||
            OFF_EFFORT.containsMatchIn(body) || THINKING_BUDGET_ZERO.containsMatchIn(body) ||
            ENABLE_THINKING_FALSE.containsMatchIn(body)
        if (off) return true
        val lower = body.lowercase()
        // 2013 + 明确在说 thinking/adaptive 的拒绝;只有 param=reasoning_effort 的普通档位错误留给 reasoningEffortRejected。
        return REJECTION_WORDS.any { it in lower } && ("thinking" in lower || "adaptive" in lower)
    }

    /**
     * MiniMax 的强制思考型号不支持 temperature/top_p/service_tier 等采样覆盖；四个适配器目前都不发温度，
     * `service_tier` 也只对 OpenAI 直连开放，这里供工厂/适配器与测试确认没有被别的路径注入。
     */
    fun forbidsSamplingOverrides(model: String): Boolean = canonical(model) in ALWAYS_THINKING_MODELS

    private val REQUIRES_ADAPTIVE = Regex("""(?<!not\s)requires?\s+adaptive\s+thinking""", RegexOption.IGNORE_CASE)
    private val ERROR_CODE_2013 = Regex(
        """(?i)(?:"|')?(?:code|status_code|statusCode)(?:"|')?\s*[:=]\s*(?:"|')?2013(?:"|')?(?![0-9])""",
    )
    private val THINKING_DISABLED = Regex(
        """(?i)thinking(?:\.type|_type|\s+type)?\s*(?:[:=]|is)?\s*["']?disabled["']?|disabled["']?\s+(?:thinking|thinking\.type)""",
    )
    private val THINKING_DISABLED_JSON = Regex("""(?i)"thinking"\s*:\s*\{\s*"type"\s*:\s*"disabled\b""")
    private val REASONING_NONE = Regex("""(?i)reasoning[._]?effort\s*(?:[:=]|is)?\s*["']?none["']?""")
    private val REASONING_NONE_JSON = Regex("""(?i)"reasoning"\s*:\s*\{\s*"effort"\s*:\s*"none\b""")
    private val OFF_EFFORT = Regex(
        """(?i)["']?(?:reasoning[._]?effort|effort)["']?\s*[:=]\s*["']?(?:none|off|disabled|false|0)(?![a-z0-9_])""",
    )
    private val THINKING_BUDGET_ZERO = Regex("""(?i)["']?thinking[._]?budget["']?\s*[:=]\s*["']?0(?![0-9])""")
    private val ENABLE_THINKING_FALSE = Regex("""(?i)["']?enable_thinking["']?\s*[:=]\s*["']?false(?![a-z0-9_])""")
    private val REJECTION_WORDS = listOf("not allowed", "not supported", "invalid", "unsupported", "requires", "must be", "must use", "cannot")
}
