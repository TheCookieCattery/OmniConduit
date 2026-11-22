package com.henry.htmlshell

import android.content.Context
import android.net.Uri

val ASSET_HOST = "appassets.androidplatform.net"

// Keep this set easy to edit. No regex.
// Provider API hosts. isAllowedHttps() also accepts dot-anchored subdomains of each
// entry, so list concrete API hosts (never a bare registrable domain).
val ALLOWED_HTTPS_HOSTS = setOf(
    // --- search / CDN (pre-existing) ---
    "api.tavily.com",
    "cdn.jsdelivr.net",
    "cdnjs.cloudflare.com",
    // --- OpenAI / Anthropic / Google / xAI ---
    "api.openai.com",
    "api.anthropic.com",
    "generativelanguage.googleapis.com",
    // Gemini Vertex (enterprise) root. Same API family, separate host — listed
    // explicitly; googleapis.com is never wildcarded.
    "aiplatform.googleapis.com",
    "api.x.ai",
    "us.api.x.ai",
    // --- DeepSeek / Mistral / Cohere / Perplexity ---
    "api.deepseek.com",
    "api.mistral.ai",
    "codestral.mistral.ai",
    "api.cohere.com",
    "api.cohere.ai",
    "api.perplexity.ai",
    // --- Moonshot / Kimi ---
    "api.moonshot.ai",
    "api.moonshot.cn",
    "api.kimi.com",
    // --- Alibaba / Qwen / DashScope ---
    "dashscope.aliyuncs.com",
    "dashscope-intl.aliyuncs.com",
    "token-plan.ap-southeast-1.maas.aliyuncs.com",
    // --- Zhipu / Z.ai ---
    "open.bigmodel.cn",
    "api.z.ai",
    // --- MiniMax ---
    "api.minimax.io",
    "api.minimaxi.com",
    // --- Meta / Tencent / ByteDance / AI21 ---
    "api.llama.com",
    "api.hunyuan.cloud.tencent.com",
    "ark.cn-beijing.volces.com",
    "api.ai21.com",
    // --- Baidu / StepFun / Xiaomi MiMo / LongCat ---
    "api.baiduqianfan.ai",
    "api.stepfun.com",
    "api.xiaomimimo.com",
    "token-plan-cn.xiaomimimo.com",
    "token-plan-sgp.xiaomimimo.com",
    "api.longcat.chat",
    // --- Reka / Upstage / Writer / Nous / Maritaca / Galadriel ---
    "api.reka.ai",
    "api.upstage.ai",
    "api.writer.com",
    "inference-api.nousresearch.com",
    "chat.maritaca.ai",
    "api.galadriel.ai",
    // --- Sber / iFlytek / Baichuan / 01.AI / 360 / SenseNova ---
    "gigachat.devices.sberbank.ru",
    "spark-api-open.xf-yun.com",
    "api.baichuan-ai.com",
    "api.lingyiwanwu.com",
    "api.360.cn",
    "token.sensenova.cn",
    // --- SEA-LION / Naver / InternLM / Ant Ling / Sarvam / PLaMo / OpenTyphoon ---
    "api.sea-lion.ai",
    "clovastudio.stream.ntruss.com",
    "chat.intern-ai.org.cn",
    "api.ant-ling.com",
    "api.sarvam.ai",
    "api.platform.preferredai.jp",
    "api.opentyphoon.ai",
    // --- Groq / Together / Fireworks / Cerebras / SambaNova / DeepInfra ---
    "api.groq.com",
    "api.together.xyz",
    "api.fireworks.ai",
    "api.cerebras.ai",
    "api.sambanova.ai",
    "api.deepinfra.com",
    // --- NVIDIA / Hugging Face / SiliconFlow / Nebius ---
    "integrate.api.nvidia.com",
    "router.huggingface.co",
    "api.siliconflow.cn",
    "api.studio.nebius.ai",
    // --- OpenRouter / Poe / Coze / AIMLAPI / 302.AI / Eden AI ---
    "openrouter.ai",
    "api.poe.com",
    "api.coze.com",
    "api.aimlapi.com",
    "api.302.ai",
    "api.edenai.co"
)

/**
 * Project / support links shown on Settings → About (both shells). Exact host match
 * ONLY: isAllowedHttps() never dot-anchors a subdomain onto these, because
 * github.com would then also admit gist.github.com and ko-fi.com would admit
 * anything.ko-fi.com. The www. entries are listed because the matcher is exact.
 */
val ALLOWED_SUPPORT_HOSTS = setOf(
    "github.com",
    "www.github.com",
    "ko-fi.com",
    "www.ko-fi.com"
)

/** Every built-in host. ALLOWED_HTTPS_HOSTS keeps its long-standing meaning and
 *  set contents; this is the union the merge and the About-sourced matcher use. */
val ALLOWED_HTTPS_BUILTINS = ALLOWED_HTTPS_HOSTS + ALLOWED_SUPPORT_HOSTS

/** Hosts whose dot-anchored subdomains are allowed (provider API hosts).
 *  Support hosts are deliberately absent — see ALLOWED_SUPPORT_HOSTS. */
val ALLOWED_HTTPS_SUBDOMAIN_ROOTS: Set<String> = ALLOWED_HTTPS_HOSTS

/**
 * User-added hosts live in their own prefs file, NOT htmlshell_migration.
 * Stored as a String set of bare lowercase hosts (no scheme, no path, no port).
 */
private const val NETWORK_PREFS = "htmlshell_network"
private const val EXTRA_HOSTS_KEY = "allowed_https_extras"

fun isAssetUrl(url: Uri): Boolean =
    url.scheme == "https" && url.host == ASSET_HOST

/** Normalizes a host to bare lowercase form, or null when it is not a usable host. */
fun normalizeHost(raw: String?): String? {
    val h = raw?.trim()?.lowercase() ?: return null
    if (h.isEmpty()) return null
    val bare = h.substringAfter("://", h).substringBefore('/').substringBefore(':')
    if (bare.isEmpty() || bare.contains(' ') || bare.contains('\\')) return null
    if (!bare.contains('.')) return null
    return bare
}

/** Extras only — the user-editable part. Never includes the hardcoded defaults. */
fun readAllowedHttpsExtras(context: Context): Set<String> {
    val raw = context.getSharedPreferences(NETWORK_PREFS, Context.MODE_PRIVATE)
        .getStringSet(EXTRA_HOSTS_KEY, emptySet()) ?: emptySet()
    return raw.mapNotNull { normalizeHost(it) }.toSet()
}

/** Replaces the extras set. Returns the stored (normalized) set. */
fun writeAllowedHttpsExtras(context: Context, hosts: Collection<String>): Set<String> {
    val clean = hosts.mapNotNull { normalizeHost(it) }.toSet()
    context.getSharedPreferences(NETWORK_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putStringSet(EXTRA_HOSTS_KEY, clean)
        .apply()
    return clean
}

/** Defaults + extras. */
fun mergedAllowedHttpsHosts(context: Context): Set<String> =
    ALLOWED_HTTPS_BUILTINS + readAllowedHttpsExtras(context)

/**
 * UI prefs that belong to the shell rather than to the network policy. They live in
 * their own file so htmlshell_network stays a pure allowlist store.
 */
private const val UI_PREFS = "htmlshell_ui"
private const val SPLASH_ANIMATION_KEY = "splash_animation"
/* Double-back-to-exit onboarding. Counts how many "Press back again to exit"
   toasts have already been shown, so only the first few presses ever explain
   themselves. Absent (fresh install) reads as 0. */
private const val DOUBLE_BACK_HINTS_KEY = "double_back_hints"

/** Startup splash (assets/loading.png, 500 ms fade + 300 ms hold). ON for every install, new or existing. */
fun readSplashAnimation(context: Context): Boolean =
    context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
        .getBoolean(SPLASH_ANIMATION_KEY, true)

fun writeSplashAnimation(context: Context, on: Boolean) {
    context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(SPLASH_ANIMATION_KEY, on)
        .apply()
}

/** How many double-back hint toasts have been shown so far. */
fun readDoubleBackHints(context: Context): Int =
    context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
        .getInt(DOUBLE_BACK_HINTS_KEY, 0)

fun writeDoubleBackHints(context: Context, value: Int) {
    context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putInt(DOUBLE_BACK_HINTS_KEY, value)
        .apply()
}

/**
 * Exact host match against built-ins + extras, plus a dot-anchored subdomain match
 * that applies ONLY to ALLOWED_HTTPS_SUBDOMAIN_ROOTS (provider API hosts) and to
 * user-added extras. Support hosts (github.com, ko-fi.com and their www. forms)
 * are exact-only, so gist.github.com and anything.ko-fi.com stay blocked.
 */
fun isAllowedHttps(url: Uri, context: Context): Boolean {
    if (url.scheme != "https") return false
    val host = url.host?.lowercase() ?: return false
    val extras = readAllowedHttpsExtras(context)
    if (host in ALLOWED_HTTPS_BUILTINS || host in extras) return true
    val roots = ALLOWED_HTTPS_SUBDOMAIN_ROOTS + extras
    return roots.any { host.endsWith(".$it") }
}
