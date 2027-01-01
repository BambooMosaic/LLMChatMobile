#include <android/log.h>
#include <jni.h>
#include <iomanip>
#include <cmath>
#include <string>
#include <unistd.h>
#include <sampling.h>

#include "logging.h"
#include "chat.h"
#include "common.h"
#include "json.h"
#include "llama.h"

template<class T>
static std::string join(const std::vector<T> &values, const std::string &delim) {
    std::ostringstream str;
    for (size_t i = 0; i < values.size(); i++) {
        str << values[i];
        if (i < values.size() - 1) { str << delim; }
    }
    return str.str();
}

/**
 * LLama resources: context, model, batch and sampler
 */
constexpr int   N_THREADS_MIN           = 2;
constexpr int   N_THREADS_MAX           = 4;
constexpr int   N_THREADS_HEADROOM      = 2;

constexpr int   DEFAULT_CONTEXT_SIZE    = 8192;
constexpr int   OVERFLOW_HEADROOM       = 4;
constexpr int   BATCH_SIZE              = 512;
constexpr float DEFAULT_SAMPLER_TEMP    = 0.3f;

/* ===== 62 轮适配（LLMChatMobile core/localllm）=====
 * 运行时可变上下文长度：原上游为 constexpr 8192 硬编码。
 * Kotlin 侧 setContextSize(n) 在 load 后按模型 n_ctx_train 收敛写入 g_context_size，
 * 上游函数内所有 DEFAULT_CONTEXT_SIZE 判定点已机械替换为 g_context_size（见下方各处）。
 */
static int g_context_size = DEFAULT_CONTEXT_SIZE;
/* 用户请求的上下文长度（0 = llama.cpp 默认语义：模型训练上下文全量），load() 时收敛到 g_context_size。 */
static int g_requested_context_size = 0;
/* 64 轮：用户请求的推理线程数（0 = 自动 hardware_concurrency 收敛），init_context 时生效。 */
static int g_requested_threads = 0;
/* 采样参数（默认沿用上游 0.3 温度；Kotlin 侧 setSamplingParams 每轮覆写）。 */
static float g_sampling_temp = DEFAULT_SAMPLER_TEMP;
static float g_sampling_top_p = 0.0f;
/* 上一轮 prompt（全量对话渲染后）的真实 token 数——usage 统计数据源。 */
static long g_last_prompt_tokens = 0;
/* 全量渲染产生的思考标签（jinja 模板支持 thinking 时非空，供 Kotlin <think> 分流）。 */
static std::string g_think_start_tag;
static std::string g_think_end_tag;
/* 64 轮适配：模板把开始标签预填进 prompt 尾部（MiniCPM5 等 enable_thinking 模板）时为 true
 * ——模型输出不再含开始标签、只含 </think>，Kotlin 分流器以「已在思考内」状态启动。 */
static bool g_think_starts_inside = false;

/* =========================================================================
 * 64 轮补适配：高级 JSON 参数（逐模型 llama.cpp 加载期/采样覆盖层）
 * Kotlin 侧白名单校验（core/localllm LocalAdvancedParams）通过后才下发原始 JSON；
 * C++ 侧用 vendored common_json（与 63 轮 messages/tools 解析同款）逐键映射，
 * 未知键/错型忽略（UI 已拦截，此处宽容兜底，绝不因坏 JSON 崩溃）。
 * 空串/解析失败 = 全默认（同时清掉上一模型的残留配置）。
 * n_ctx / n_threads 两键不在此处理——它们与编辑对话框简单字段的覆盖合并在
 * Kotlin 侧完成（setRequestedContextSize / setRequestedThreads），避免双写口径分叉。
 * 生效点：
 * - load()：no_mmap/mlock 折算 load_mode（llama_model_params；NONE=纯读、
 *   MLOCK=纯读+mlock、MMAP_MLOCK=mmap+mlock，映射对齐 llama-model-loader.cpp:570）
 * - init_context()：n_batch/n_ubatch/flash_attn/cache_type_k/v/rope_*（llama_context_params）
 * - new_sampler_with()：temperature/top_k/top_p/min_p/repeat_penalty（JSON 覆盖每轮请求值）
 * ========================================================================= */
struct advanced_params {
    bool has = false;              /* JSON 解析成功为对象即 true（各键独立生效） */
    int  n_batch = 0;              /* > 0 生效 */
    int  n_ubatch = 0;             /* > 0 生效 */
    int  flash_attn = -1;          /* >= 0 生效（0 disabled / 1 enabled） */
    int  cache_type_k = -1;        /* ggml_type or -1 = 不覆盖 */
    int  cache_type_v = -1;
    int  load_mode = -1;           /* llama_load_mode or -1 = 默认 AUTO */
    int  rope_scaling = -1;        /* llama_rope_scaling_type or -1 = 不覆盖 */
    float rope_freq_base = 0.0f;   /* > 0 生效（llama.cpp 语义 0 = from model） */
    float rope_freq_scale = 0.0f;  /* > 0 生效 */
    float temp = -1.0f;            /* >= 0 生效（覆盖每轮请求温度） */
    int  top_k = -1;               /* >= 0 生效（0 = vocab size，llama.cpp 语义） */
    float top_p = -1.0f;           /* >= 0 生效 */
    float min_p = -1.0f;           /* >= 0 生效 */
    float penalty_repeat = -1.0f;  /* >= 0 生效 */
};
static advanced_params g_advanced;

/* KV cache 量化档位名 → ggml_type（与 Kotlin 白名单 ALLOWED_CACHE_TYPES 一一对应）。 */
static int ggml_type_from_name(const std::string & s) {
    if (s == "f16")  { return (int) GGML_TYPE_F16;  }
    if (s == "bf16") { return (int) GGML_TYPE_BF16; }
    if (s == "q8_0") { return (int) GGML_TYPE_Q8_0; }
    if (s == "q4_0") { return (int) GGML_TYPE_Q4_0; }
    if (s == "q4_1") { return (int) GGML_TYPE_Q4_1; }
    if (s == "q5_0") { return (int) GGML_TYPE_Q5_0; }
    if (s == "q5_1") { return (int) GGML_TYPE_Q5_1; }
    return -1;
}

/* 逐键解析 + 映射（宽容：未知键忽略、错型忽略、未知枚举值忽略）。 */
static void apply_advanced_json(const std::string & json_text) {
    g_advanced = advanced_params{};
    if (json_text.empty()) { return; }  /* 空串 = 未配置（残留已随重置清掉） */
    auto parsed = common_json::parse_no_throw(json_text);
    if (parsed.is_discarded() || !parsed.is_object()) {
        LOGw("%s: advanced params JSON invalid, all defaults apply", __func__);
        return;
    }
    g_advanced.has = true;

    auto int_key = [&](const char * key) -> long long {
        return parsed.contains(key) && parsed.at(key).is_number_integer()
            ? (long long) parsed.at(key).get<int>() : -1;
    };
    auto double_key = [&](const char * key) -> double {
        return parsed.contains(key) && parsed.at(key).is_number()
            ? parsed.at(key).get<double>() : -1.0;
    };
    auto bool_key = [&](const char * key) -> int {
        return parsed.contains(key) && parsed.at(key).is_boolean()
            ? (parsed.at(key).get<bool>() ? 1 : 0) : -1;
    };
    auto string_key = [&](const char * key) -> std::string {
        return parsed.contains(key) && parsed.at(key).is_string()
            ? parsed.at(key).get<std::string>() : std::string();
    };

    if (int_key("n_batch") > 0)   { g_advanced.n_batch = (int) int_key("n_batch"); }
    if (int_key("n_ubatch") > 0)  { g_advanced.n_ubatch = (int) int_key("n_ubatch"); }

    /* mmap/mlock → load_mode 折算（组合语义见结构体注释）。 */
    const int no_mmap = bool_key("no_mmap");
    const int mlock   = bool_key("mlock");
    if (no_mmap == 1) {
        g_advanced.load_mode = (mlock == 1) ? (int) LLAMA_LOAD_MODE_MLOCK : (int) LLAMA_LOAD_MODE_NONE;
    } else if (mlock == 1) {
        g_advanced.load_mode = (int) LLAMA_LOAD_MODE_MMAP_MLOCK;
    }

    const int fa = bool_key("flash_attn");
    if (fa >= 0) { g_advanced.flash_attn = fa; }

    const int ct_k = ggml_type_from_name(string_key("cache_type_k"));
    if (ct_k >= 0) { g_advanced.cache_type_k = ct_k; }
    const int ct_v = ggml_type_from_name(string_key("cache_type_v"));
    if (ct_v >= 0) { g_advanced.cache_type_v = ct_v; }

    const std::string rope_scaling = string_key("rope_scaling_type");
    if      (rope_scaling == "none")   { g_advanced.rope_scaling = (int) LLAMA_ROPE_SCALING_TYPE_NONE; }
    else if (rope_scaling == "linear") { g_advanced.rope_scaling = (int) LLAMA_ROPE_SCALING_TYPE_LINEAR; }
    else if (rope_scaling == "yarn" || rope_scaling == "yaarn") {
        g_advanced.rope_scaling = (int) LLAMA_ROPE_SCALING_TYPE_YARN;
    }

    const double rope_base  = double_key("rope_freq_base");
    if (rope_base > 0.0)  { g_advanced.rope_freq_base = (float) rope_base; }
    const double rope_scale = double_key("rope_freq_scale");
    if (rope_scale > 0.0) { g_advanced.rope_freq_scale = (float) rope_scale; }

    /* 采样覆盖（加载期不消费，每轮 new_sampler_with 重建采样器时套用）。 */
    const double temp = double_key("temperature");
    if (temp >= 0.0) { g_advanced.temp = (float) temp; }
    const long long top_k = int_key("top_k");
    if (top_k >= 0) { g_advanced.top_k = (int) top_k; }
    const double top_p = double_key("top_p");
    if (top_p >= 0.0) { g_advanced.top_p = (float) top_p; }
    const double min_p = double_key("min_p");
    if (min_p >= 0.0) { g_advanced.min_p = (float) min_p; }
    const double rep = double_key("repeat_penalty");
    if (rep >= 0.0) { g_advanced.penalty_repeat = (float) rep; }

    LOGi("%s: advanced params applied (batch=%d ubatch=%d fa=%d type_k=%d type_v=%d "
         "load_mode=%d rope=%d rope_base=%.1f rope_scale=%.3f temp=%.2f top_k=%d top_p=%.2f "
         "min_p=%.2f rep=%.2f)",
         __func__, g_advanced.n_batch, g_advanced.n_ubatch, g_advanced.flash_attn,
         g_advanced.cache_type_k, g_advanced.cache_type_v, g_advanced.load_mode,
         g_advanced.rope_scaling, g_advanced.rope_freq_base, g_advanced.rope_freq_scale,
         g_advanced.temp, g_advanced.top_k, g_advanced.top_p, g_advanced.min_p,
         g_advanced.penalty_repeat);
}

static llama_model                      * g_model;
static llama_context                    * g_context;
static common_batch                       g_batch;
static common_chat_templates_ptr          g_chat_templates;
static common_sampler                   * g_sampler;

extern "C"
JNIEXPORT void JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_init(JNIEnv *env, jobject /*unused*/, jstring nativeLibDir) {
    // Set llama log handler to Android
    llama_log_set(aichat_android_log_callback, nullptr);

    // Loading all CPU backend variants
    const auto *path_to_backend = env->GetStringUTFChars(nativeLibDir, 0);
    LOGi("Loading backends from %s", path_to_backend);
    ggml_backend_load_all_from_path(path_to_backend);
    env->ReleaseStringUTFChars(nativeLibDir, path_to_backend);

    // Initialize backends
    llama_backend_init();
    LOGi("Backend initiated; Log handler set.");
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_load(JNIEnv *env, jobject, jstring jmodel_path) {
    llama_model_params model_params = llama_model_default_params();
    // 64 轮补适配：高级 JSON 的 no_mmap/mlock 折算 load_mode（AUTO=默认路径不变）
    if (g_advanced.has && g_advanced.load_mode >= 0) {
        model_params.load_mode = (enum llama_load_mode) g_advanced.load_mode;
        LOGi("%s: advanced load_mode = %d", __func__, g_advanced.load_mode);
    }

    const auto *model_path = env->GetStringUTFChars(jmodel_path, 0);
    LOGd("%s: Loading model from: \n%s\n", __func__, model_path);

    auto *model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(jmodel_path, model_path);
    if (!model) {
        return 1;
    }
    g_model = model;
    // 64 轮适配：上下文语义对齐 llama.cpp（common_params.n_ctx 默认 0 == 训练上下文全量）。
    // - 显式值：原样生效（不再压回训练上下文，62 轮 min(8192, trained) 自动钳制废弃；
    //   超训练值由 init_context 打警告日志，内存风险由 Kotlin 侧加载前 KV 预检拦）；
    // - 0（未指定）：模型训练上下文全量（训练值未知时保守回退 4096）。
    const int trained = (int) llama_model_n_ctx_train(g_model);
    if (g_requested_context_size > 0) {
        g_context_size = g_requested_context_size;
    } else {
        g_context_size = trained > 0 ? trained : 4096;
    }
    if (g_context_size < 256) { g_context_size = 256; }  // 硬下限防误配
    LOGi("%s: effective context size = %d (requested %d, trained %d)",
         __func__, g_context_size, g_requested_context_size, trained);
    return 0;
}

static llama_context *init_context(llama_model *model, const int n_ctx = 0) {
    if (!model) {
        LOGe("%s: model cannot be null", __func__);
        return nullptr;
    }

    // Multi-threading setup
    const int n_threads = std::max(N_THREADS_MIN, std::min(N_THREADS_MAX,
                                                     (int) sysconf(_SC_NPROCESSORS_ONLN) -
                                                     N_THREADS_HEADROOM));
    // 64 轮适配：用户显式线程数（g_requested_threads > 0）优先于自动收敛值
    //（Kotlin 侧已按 1~核数校验；0 = 保持自动口径）
    const int effective_threads =
            g_requested_threads > 0 ? g_requested_threads : n_threads;
    LOGi("%s: Using %d threads (auto %d)", __func__, effective_threads, n_threads);

    // Context parameters setup
    llama_context_params ctx_params = llama_context_default_params();
    // 62 轮适配：n_ctx == 0 时取运行时收敛值 g_context_size（load() 已按 n_ctx_train 收敛）
    const int trained_context_size = llama_model_n_ctx_train(model);
    const int effective_n_ctx = n_ctx > 0 ? n_ctx : g_context_size;
    if (effective_n_ctx > trained_context_size) {
        LOGw("%s: Model was trained with only %d context size! Enforcing %d context size...",
             __func__, trained_context_size, effective_n_ctx);
    }
    ctx_params.n_ctx = effective_n_ctx;
    ctx_params.n_batch = BATCH_SIZE;
    ctx_params.n_ubatch = BATCH_SIZE;
    ctx_params.n_threads = effective_threads;
    ctx_params.n_threads_batch = effective_threads;
    // 64 轮补适配：高级 JSON 覆盖批大小/flash_attn/KV 量化/RoPE（加载前生效；
    // 各键未配置时保持上方默认，flash_attn/KV 量化不被后端支持时 llama.cpp 报错经横幅透出）
    if (g_advanced.has) {
        if (g_advanced.n_batch > 0)      { ctx_params.n_batch = (uint32_t) g_advanced.n_batch; }
        if (g_advanced.n_ubatch > 0)     { ctx_params.n_ubatch = (uint32_t) g_advanced.n_ubatch; }
        if (g_advanced.flash_attn >= 0)  { ctx_params.flash_attn_type = (enum llama_flash_attn_type) g_advanced.flash_attn; }
        if (g_advanced.cache_type_k >= 0){ ctx_params.type_k = (enum ggml_type) g_advanced.cache_type_k; }
        if (g_advanced.cache_type_v >= 0){ ctx_params.type_v = (enum ggml_type) g_advanced.cache_type_v; }
        if (g_advanced.rope_scaling >= 0){ ctx_params.rope_scaling_type = (enum llama_rope_scaling_type) g_advanced.rope_scaling; }
        if (g_advanced.rope_freq_base > 0.0f)  { ctx_params.rope_freq_base = g_advanced.rope_freq_base; }
        if (g_advanced.rope_freq_scale > 0.0f) { ctx_params.rope_freq_scale = g_advanced.rope_freq_scale; }
        LOGi("%s: advanced overrides (batch=%d ubatch=%d fa=%d type_k=%d type_v=%d rope=%d)",
             __func__, g_advanced.n_batch, g_advanced.n_ubatch, g_advanced.flash_attn,
             g_advanced.cache_type_k, g_advanced.cache_type_v, g_advanced.rope_scaling);
    }
    auto *context = llama_init_from_model(g_model, ctx_params);
    if (context == nullptr) {
        LOGe("%s: llama_init_from_model() returned null)", __func__);
    }
    return context;
}

static common_sampler *new_sampler(float temp) {
    common_params_sampling sparams;
    sparams.temp = temp;
    return common_sampler_init(g_model, sparams);
}

/* 62 轮适配：带 top_p 的采样器构造（top_p <= 0 = 不设置，沿用 llama.cpp 默认）。
 * 64 轮补适配：高级 JSON 采样覆盖（temperature/top_k/top_p/min_p/repeat_penalty），
 * JSON 配置了对应键则覆盖每轮请求值（JSON = 高级覆盖层）；sparams 默认值
 * temp 0.80 / top_k 40 / top_p 0.95 / min_p 0.05 / penalty_repeat 1.0 保持 llama.cpp 原样。 */
static common_sampler *new_sampler_with(float temp, float top_p) {
    common_params_sampling sparams;
    if (g_advanced.has) {
        if (g_advanced.temp >= 0.0f)          { temp = g_advanced.temp; }
        if (g_advanced.top_k >= 0)            { sparams.top_k = g_advanced.top_k; }
        if (g_advanced.top_p >= 0.0f)         { top_p = g_advanced.top_p; }
        if (g_advanced.min_p >= 0.0f)         { sparams.min_p = g_advanced.min_p; }
        if (g_advanced.penalty_repeat >= 0.0f){ sparams.penalty_repeat = g_advanced.penalty_repeat; }
    }
    sparams.temp = temp;
    if (top_p > 0.0f && top_p < 1.0f) { sparams.top_p = top_p; }
    return common_sampler_init(g_model, sparams);
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_prepare(JNIEnv * /*env*/, jobject /*unused*/) {
    auto *context = init_context(g_model);
    if (!context) { return 1; }
    g_context = context;
    g_batch = common_batch(context);
    g_chat_templates = common_chat_templates_init(g_model, "");
    g_sampler = new_sampler(DEFAULT_SAMPLER_TEMP);
    return 0;
}

static std::string get_backend() {
    std::vector<std::string> backends;
    for (size_t i = 0; i < ggml_backend_reg_count(); i++) {
        auto *reg = ggml_backend_reg_get(i);
        std::string name = ggml_backend_reg_name(reg);
        if (name != "CPU") {
            backends.push_back(ggml_backend_reg_name(reg));
        }
    }
    return backends.empty() ? "CPU" : join(backends, ",");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_systemInfo(JNIEnv *env, jobject /*unused*/) {
    return env->NewStringUTF(llama_print_system_info());
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_benchModel(JNIEnv *env, jobject /*unused*/, jint pp, jint tg,
                                                      jint pl, jint nr) {
    auto *context = init_context(g_model, pp);
    if (!context) {
        const auto *const err_msg = "Fail to init_context! Bench aborted.";
        LOGe(err_msg);
        return env->NewStringUTF(err_msg);
    }

    auto pp_avg = 0.0;
    auto tg_avg = 0.0;
    auto pp_std = 0.0;
    auto tg_std = 0.0;

    const uint32_t n_ctx = llama_n_ctx(context);
    LOGi("n_ctx = %d", n_ctx);

    int i, j;
    int nri;
    for (nri = 0; nri < nr; nri++) {
        LOGi("Benchmark prompt processing (pp = %d)", pp);

        common_batch batch(context);

        const int n_tokens = pp;
        for (i = 0; i < n_tokens; i++) {
            batch.add(0, i, 0, false);
        }

        batch.set_output(batch.size() - 1, true);
        llama_memory_clear(llama_get_memory(context), false);

        const auto t_pp_start = ggml_time_us();
        if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            LOGe("llama_decode() failed during prompt processing");
        }
        const auto t_pp_end = ggml_time_us();

        // bench text generation

        LOGi("Benchmark text generation (tg = %d)", tg);

        llama_memory_clear(llama_get_memory(context), false);
        const auto t_tg_start = ggml_time_us();
        for (i = 0; i < tg; i++) {
            batch.clear();
            for (j = 0; j < pl; j++) {
                batch.add(0, i, j, true);
            }

            if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                LOGe("llama_decode() failed during text generation");
            }
        }
        const auto t_tg_end = ggml_time_us();

        llama_memory_clear(llama_get_memory(context), false);

        const auto t_pp = double(t_pp_end - t_pp_start) / 1000000.0;
        const auto t_tg = double(t_tg_end - t_tg_start) / 1000000.0;

        const auto speed_pp = double(pp) / t_pp;
        const auto speed_tg = double(pl * tg) / t_tg;

        pp_avg += speed_pp;
        tg_avg += speed_tg;

        pp_std += speed_pp * speed_pp;
        tg_std += speed_tg * speed_tg;

        LOGi("pp %f t/s, tg %f t/s", speed_pp, speed_tg);
    }

    llama_free(context);

    pp_avg /= double(nr);
    tg_avg /= double(nr);

    if (nr > 1) {
        pp_std = sqrt(pp_std / double(nr - 1) - pp_avg * pp_avg * double(nr) / double(nr - 1));
        tg_std = sqrt(tg_std / double(nr - 1) - tg_avg * tg_avg * double(nr) / double(nr - 1));
    } else {
        pp_std = 0;
        tg_std = 0;
    }

    char model_desc[128];
    llama_model_desc(g_model, model_desc, sizeof(model_desc));

    const auto model_size = double(llama_model_size(g_model)) / 1024.0 / 1024.0 / 1024.0;
    const auto model_n_params = double(llama_model_n_params(g_model)) / 1e9;

    const auto backend = get_backend();
    std::stringstream result;
    result << std::setprecision(3);
    result << "| model | size | params | backend | test | t/s |\n";
    result << "| --- | --- | --- | --- | --- | --- |\n";
    result << "| " << model_desc << " | " << model_size << "GiB | " << model_n_params << "B | "
           << backend << " | pp " << pp << " | " << pp_avg << " ± " << pp_std << " |\n";
    result << "| " << model_desc << " | " << model_size << "GiB | " << model_n_params << "B | "
           << backend << " | tg " << tg << " | " << tg_avg << " ± " << tg_std << " |\n";
    return env->NewStringUTF(result.str().c_str());
}


/**
 * Completion loop's long-term states:
 * - chat management
 * - position tracking
 */
constexpr const char *ROLE_SYSTEM       = "system";
constexpr const char *ROLE_USER         = "user";
constexpr const char *ROLE_ASSISTANT    = "assistant";

static std::vector<common_chat_msg> chat_msgs;
static llama_pos system_prompt_position;
static llama_pos current_position;

static void reset_long_term_states(const bool clear_kv_cache = true) {
    chat_msgs.clear();
    system_prompt_position = 0;
    current_position = 0;

    if (clear_kv_cache)
        llama_memory_clear(llama_get_memory(g_context), false);
}

/**
 * TODO-hyin: implement sliding-window version as a better alternative
 *
 * Context shifting by discarding the older half of the tokens appended after system prompt:
 * - take the [system_prompt_position] first tokens from the original prompt
 * - take half of the last (system_prompt_position - system_prompt_position) tokens
 * - recompute the logits in batches
 */
static void shift_context() {
    const int n_discard = (current_position - system_prompt_position) / 2;
    LOGi("%s: Discarding %d tokens", __func__, n_discard);
    llama_memory_seq_rm(llama_get_memory(g_context), 0, system_prompt_position, system_prompt_position + n_discard);
    llama_memory_seq_add(llama_get_memory(g_context), 0, system_prompt_position + n_discard, current_position, -n_discard);
    current_position -= n_discard;
    LOGi("%s: Context shifting done! Current position: %d", __func__, current_position);
}

static std::string chat_add_and_format(const std::string &role, const std::string &content) {
    common_chat_msg new_msg;
    new_msg.role = role;
    new_msg.content = content;
    auto formatted = common_chat_format_single(
            g_chat_templates.get(), chat_msgs, new_msg, role == ROLE_USER, /* use_jinja */ false);
    chat_msgs.push_back(new_msg);
    LOGi("%s: Formatted and added %s message: \n%s\n", __func__, role.c_str(), formatted.c_str());
    return formatted;
}

/**
 * Completion loop's short-term states:
 * - stop generation position
 * - token chars caching
 * - current assistant message being generated
 */
static llama_pos stop_generation_position;
static std::string cached_token_chars;
static std::ostringstream assistant_ss;

static void reset_short_term_states() {
    stop_generation_position = 0;
    cached_token_chars.clear();
    assistant_ss.str("");
}

static int decode_tokens_in_batches(
        llama_context *context,
        common_batch &batch,
        const llama_tokens &tokens,
        const llama_pos start_pos,
        const bool compute_last_logit = false) {
    // Process tokens in batches using the global batch
    LOGd("%s: Decode %d tokens starting at position %d", __func__, (int) tokens.size(), start_pos);
    for (int i = 0; i < (int) tokens.size(); i += BATCH_SIZE) {
        const int cur_batch_size = std::min((int) tokens.size() - i, BATCH_SIZE);
        batch.clear();
        LOGv("%s: Preparing a batch size of %d starting at: %d", __func__, cur_batch_size, i);

        // Shift context if current batch cannot fit into the context
        if (start_pos + i + cur_batch_size >= g_context_size - OVERFLOW_HEADROOM) {
            LOGw("%s: Current batch won't fit into context! Shifting...", __func__);
            shift_context();
        }

        // Add tokens to the batch with proper positions
        for (int j = 0; j < cur_batch_size; j++) {
            const llama_token token_id = tokens[i + j];
            const llama_pos position = start_pos + i + j;
            const bool want_logit = compute_last_logit && (i + j == tokens.size() - 1);
            batch.add(token_id, position, 0, want_logit);
        }

        // Decode this batch
        const int decode_result = llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get());
        if (decode_result) {
            LOGe("%s: llama_decode failed w/ %d", __func__, decode_result);
            return 1;
        }
    }
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_processSystemPrompt(
        JNIEnv *env,
        jobject /*unused*/,
        jstring jsystem_prompt
) {
    // Reset long-term & short-term states
    reset_long_term_states();
    reset_short_term_states();

    // Obtain system prompt from JEnv
    const auto *system_prompt = env->GetStringUTFChars(jsystem_prompt, nullptr);
    LOGd("%s: System prompt received: \n%s", __func__, system_prompt);
    std::string formatted_system_prompt(system_prompt);

    // Format system prompt if applicable
    const bool has_chat_template = common_chat_templates_was_explicit(g_chat_templates.get());
    if (has_chat_template) {
        formatted_system_prompt = chat_add_and_format(ROLE_SYSTEM, system_prompt);
    }
    env->ReleaseStringUTFChars(jsystem_prompt, system_prompt);

    // Tokenize system prompt
    const auto system_tokens = common_tokenize(g_context, formatted_system_prompt,
                                               has_chat_template, has_chat_template);
    for (auto id: system_tokens) {
        LOGv("token: `%s`\t -> `%d`", common_token_to_piece(g_context, id).c_str(), id);
    }

    // Handle context overflow
    const int max_batch_size = g_context_size - OVERFLOW_HEADROOM;
    if ((int) system_tokens.size() > max_batch_size) {
        LOGe("%s: System prompt too long for context! %d tokens, max: %d",
             __func__, (int) system_tokens.size(), max_batch_size);
        return 1;
    }

    // Decode system tokens in batches
    if (decode_tokens_in_batches(g_context, g_batch, system_tokens, current_position)) {
        LOGe("%s: llama_decode() failed!", __func__);
        return 2;
    }

    // Update position
    system_prompt_position = current_position = (int) system_tokens.size();
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_processUserPrompt(
        JNIEnv *env,
        jobject /*unused*/,
        jstring juser_prompt,
        jint n_predict
) {
    // Reset short-term states
    reset_short_term_states();

    // Obtain and tokenize user prompt
    const auto *const user_prompt = env->GetStringUTFChars(juser_prompt, nullptr);
    LOGd("%s: User prompt received: \n%s", __func__, user_prompt);
    std::string formatted_user_prompt(user_prompt);

    // Format user prompt if applicable
    const bool has_chat_template = common_chat_templates_was_explicit(g_chat_templates.get());
    if (has_chat_template) {
        formatted_user_prompt = chat_add_and_format(ROLE_USER, user_prompt);
    }
    env->ReleaseStringUTFChars(juser_prompt, user_prompt);

    // Decode formatted user prompts
    auto user_tokens = common_tokenize(g_context, formatted_user_prompt, has_chat_template, has_chat_template);
    for (auto id: user_tokens) {
        LOGv("token: `%s`\t -> `%d`", common_token_to_piece(g_context, id).c_str(), id);
    }

    // Ensure user prompt doesn't exceed the context size by truncating if necessary.
    const int user_prompt_size = (int) user_tokens.size();
    const int max_batch_size = g_context_size - OVERFLOW_HEADROOM;
    if (user_prompt_size > max_batch_size) {
        const int skipped_tokens = user_prompt_size - max_batch_size;
        user_tokens.resize(max_batch_size);
        LOGw("%s: User prompt too long! Skipped %d tokens!", __func__, skipped_tokens);
    }

    // Decode user tokens in batches
    if (decode_tokens_in_batches(g_context, g_batch, user_tokens, current_position, true)) {
        LOGe("%s: llama_decode() failed!", __func__);
        return 2;
    }

    // Update position
    current_position += user_prompt_size;
    stop_generation_position = current_position + user_prompt_size + n_predict;
    return 0;
}

static bool is_valid_utf8(const char *string) {
    if (!string) { return true; }

    const auto *bytes = (const unsigned char *) string;
    int num;

    while (*bytes != 0x00) {
        if ((*bytes & 0x80) == 0x00) {
            // U+0000 to U+007F
            num = 1;
        } else if ((*bytes & 0xE0) == 0xC0) {
            // U+0080 to U+07FF
            num = 2;
        } else if ((*bytes & 0xF0) == 0xE0) {
            // U+0800 to U+FFFF
            num = 3;
        } else if ((*bytes & 0xF8) == 0xF0) {
            // U+10000 to U+10FFFF
            num = 4;
        } else {
            return false;
        }

        bytes += 1;
        for (int i = 1; i < num; ++i) {
            if ((*bytes & 0xC0) != 0x80) {
                return false;
            }
            bytes += 1;
        }
    }
    return true;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_generateNextToken(
        JNIEnv *env,
        jobject /*unused*/
) {
    // Infinite text generation via context shifting
    if (current_position >= g_context_size - OVERFLOW_HEADROOM) {
        LOGw("%s: Context full! Shifting...", __func__);
        shift_context();
    }

    // Stop if reaching the marked position
    if (current_position >= stop_generation_position) {
        LOGw("%s: STOP: hitting stop position: %d", __func__, stop_generation_position);
        return nullptr;
    }

    // Sample next token
    const auto new_token_id = common_sampler_sample(g_sampler, g_context, -1);
    common_sampler_accept(g_sampler, new_token_id, true);

    // Populate the batch with new token, then decode
    g_batch.clear();
    g_batch.add(new_token_id, current_position, 0, true);
    if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
        LOGe("%s: llama_decode() failed for generated token", __func__);
        return nullptr;
    }

    // Update position
    current_position++;

    // Stop if next token is EOG
    if (llama_vocab_is_eog(llama_model_get_vocab(g_model), new_token_id)) {
        LOGd("id: %d,\tIS EOG!\nSTOP.", new_token_id);
        chat_add_and_format(ROLE_ASSISTANT, assistant_ss.str());
        return nullptr;
    }

    // If not EOG, convert to text
    auto new_token_chars = common_token_to_piece(g_context, new_token_id);
    cached_token_chars += new_token_chars;

    // Create and return a valid UTF-8 Java string
    jstring result = nullptr;
    if (is_valid_utf8(cached_token_chars.c_str())) {
        result = env->NewStringUTF(cached_token_chars.c_str());
        LOGv("id: %d,\tcached: `%s`,\tnew: `%s`", new_token_id, cached_token_chars.c_str(), new_token_chars.c_str());

        assistant_ss << cached_token_chars;
        cached_token_chars.clear();
    } else {
        LOGv("id: %d,\tappend to cache", new_token_id);
        result = env->NewStringUTF("");
    }
    return result;
}


extern "C"
JNIEXPORT void JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_unload(JNIEnv * /*unused*/, jobject /*unused*/) {
    // Reset long-term & short-term states
    reset_long_term_states();
    reset_short_term_states();

    // Free up resources
    common_sampler_free(g_sampler);
    g_chat_templates.reset();
    g_batch = common_batch();
    llama_free(g_context);
    llama_model_free(g_model);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_shutdown(JNIEnv *, jobject /*unused*/) {
    llama_backend_free();
}

/* =========================================================================
 * 62 轮适配扩展（LLMChatMobile core/localllm）——全部为新增函数，不改上游函数体。
 * 语义：每一轮把「系统提示词 + 全量历史」重新渲染并预填充（与云端 API 每轮发送
 * 完整历史同构），规避 JNI 内部 chat_msgs/KV 增量状态与应用消息分叉树不同步的问题；
 * 代价是每轮重新 prefill（小模型 + 手机 CPU 上可接受），正确性优先。
 * ========================================================================= */

extern "C"
JNIEXPORT void JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_setRequestedContextSize(
        JNIEnv * /*unused*/, jobject /*unused*/, jint n_ctx) {
    g_requested_context_size = n_ctx;
}

/* 64 轮适配：设置推理线程数（0 = 自动 hardware_concurrency 收敛；init_context 时生效）。 */
extern "C"
JNIEXPORT void JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_setRequestedThreads(
        JNIEnv * /*unused*/, jobject /*unused*/, jint n_threads) {
    g_requested_threads = n_threads;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_setSamplingParams(
        JNIEnv * /*unused*/, jobject /*unused*/, jfloat temp, jfloat top_p) {
    g_sampling_temp = temp;
    g_sampling_top_p = top_p;
}

/* 64 轮补适配：下发高级 JSON 参数（加载前调用；空串 = 清空回默认）。
 * Kotlin 侧已过白名单校验门禁，此处宽容兜底（坏 JSON 只告警不崩）。 */
extern "C"
JNIEXPORT void JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_setAdvancedParams(
        JNIEnv *env, jobject /*unused*/, jstring jjson) {
    if (jjson == nullptr) {
        apply_advanced_json("");
        return;
    }
    const auto *json = env->GetStringUTFChars(jjson, nullptr);
    const std::string text = json ? json : "";
    if (json != nullptr) { env->ReleaseStringUTFChars(jjson, json); }
    apply_advanced_json(text);
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_nCtxTrain(JNIEnv * /*unused*/, jobject /*unused*/) {
    if (!g_model) { return 0; }
    return (jint) llama_model_n_ctx_train(g_model);
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_effectiveContextSize(JNIEnv * /*unused*/, jobject /*unused*/) {
    return g_context_size;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_lastPromptTokens(JNIEnv * /*unused*/, jobject /*unused*/) {
    return (jint) g_last_prompt_tokens;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_modelDesc(JNIEnv *env, jobject /*unused*/) {
    if (!g_model) { return env->NewStringUTF(""); }
    char desc[160];
    llama_model_desc(g_model, desc, sizeof(desc));
    return env->NewStringUTF(desc);
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_nativeThinkStartTag(JNIEnv *env, jobject /*unused*/) {
    return env->NewStringUTF(g_think_start_tag.c_str());
}

/* 64 轮适配：预填检测——渲染完成后若 prompt 尾部（容差尾部空白）恰为开始标签，
 * 即模板预填形态（MiniCPM5 等 enable_thinking 模板），模型流不含开始标签。 */
static void update_think_prefill(const std::string &formatted) {
    g_think_starts_inside = false;
    if (g_think_start_tag.empty()) { return; }
    std::string trimmed = formatted;
    while (!trimmed.empty() && (trimmed.back() == '\n' || trimmed.back() == '\r' ||
                                trimmed.back() == ' ' || trimmed.back() == '\t')) {
        trimmed.pop_back();
    }
    if (trimmed.size() >= g_think_start_tag.size() &&
        trimmed.compare(trimmed.size() - g_think_start_tag.size(),
                        g_think_start_tag.size(), g_think_start_tag) == 0) {
        g_think_starts_inside = true;
        LOGi("%s: think start tag prefilled in prompt, stream starts inside think", __func__);
    }
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_nativeThinkStartsInside(JNIEnv *env, jobject /*unused*/) {
    return g_think_starts_inside ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_nativeThinkEndTag(JNIEnv *env, jobject /*unused*/) {
    return env->NewStringUTF(g_think_end_tag.c_str());
}

/* 63 轮适配：渲染产物 → token 化 + 上下文硬校验 + 采样器重建 + 批量预填充 + 位置推进。
 * 从 processFullConversation 尾部抽取共用（行为逐字节一致），供带工具渲染路径复用。
 * 返回值：0 成功 / 2 token 超出上下文 / 3 decode 失败。
 */
static jint prefill_and_arm(const std::string &formatted, jint n_predict) {
    // Tokenize：显式模板产物已含特殊 token（add_special=false）；
    // 无显式模板的通用渲染交由 vocab 默认的 BOS 语义（add_special=true）。
    const bool has_chat_template = common_chat_templates_was_explicit(g_chat_templates.get());
    const auto tokens = common_tokenize(g_context, formatted, !has_chat_template, true);

    // 上下文硬校验（Kotlin 侧已按 budget 裁剪历史，此处兜底防溢出）
    const int max_tokens = g_context_size - OVERFLOW_HEADROOM;
    if ((int) tokens.size() > max_tokens) {
        LOGe("%s: prompt %d tokens exceeds context %d", __func__, (int) tokens.size(), g_context_size);
        return 2;
    }

    // 重建采样器（应用本轮温度/top_p）
    common_sampler_free(g_sampler);
    g_sampler = new_sampler_with(g_sampling_temp, g_sampling_top_p);
    if (!g_sampler) { return 3; }

    // 批量预填充（最后一位取 logit 供采样）
    if (decode_tokens_in_batches(g_context, g_batch, tokens, current_position, true)) {
        LOGe("%s: decode failed", __func__);
        return 3;
    }

    current_position = (int) tokens.size();
    system_prompt_position = 0;
    g_last_prompt_tokens = (long) tokens.size();

    // 生成长度收敛：请求值与剩余上下文取小（至少留 2 位余量）
    int predict = n_predict > 0 ? n_predict : 1024;
    const int remaining = g_context_size - OVERFLOW_HEADROOM - current_position;
    if (remaining <= 0) { return 2; }
    stop_generation_position = current_position + std::min(predict, remaining);
    LOGi("%s: prompt %d tokens, n_predict %d, stop at %d",
         __func__, (int) tokens.size(), predict, stop_generation_position);
    return 0;
}

/* =========================================================================
 * 63 轮适配（LLMChatMobile core/localllm）——智能体本地路径的工具声明透传。
 * 新增独立 JNI 函数，不改上游函数体；改动全部隔离在本适配层。
 *
 * messagesJson = OpenAI chat 格式消息数组（role/content/tool_calls/tool_call_id，
 * 由 Kotlin 侧 LocalWireJson 构造，与云端 wire 层同构）；
 * toolsJson = OpenAI tools 数组（type=function + function{name,description,parameters}）。
 *
 * 渲染走 jinja（llama.cpp minja 模板原生支持 tools 透传：Qwen3 等模板会在 system
 * 内声明工具并教学 <tool_call> 输出约定——这是本地 Agent 工具调用的提示侧基础）。
 * jinja 失败（罕见模板不支持）时回退纯文本渲染，并把工具清单以文本追加到 system
 * 末尾，保证模型至少仍能从提示词得知可用工具（解析靠 Kotlin 侧 <tool_call> 块解析器）。
 * 返回值：0 成功 / 1 无模型/JSON 解析失败 / 2 超上下文 / 3 decode 失败。
 * ========================================================================= */

/* 工具清单 → 纯文本（jinja 回退路径用；schema 压缩成单行防超长）。 */
static std::string tools_as_plain_text(const std::vector<common_chat_tool> &tools) {
    if (tools.empty()) { return ""; }
    std::string out = "\n\n[可用工具] 调用方式：在回复中输出 <tool_call>{\"name\":\"工具名\",\"arguments\":{...参数}}</tool_call>，每个调用一个块。可用工具：";
    for (const auto &t : tools) {
        out += "\n- " + t.name + ": " + t.description;
        if (!t.parameters.empty()) { out += "（参数 JSON Schema: " + t.parameters + "）"; }
    }
    return out;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_processFullConversationWithTools(
        JNIEnv *env,
        jobject /*unused*/,
        jstring jsystem_prompt,
        jstring jmessages_json,
        jstring jtools_json,
        jint n_predict) {
    if (!g_model || !g_context) { return 1; }

    // 重置长短期状态（每轮全量重渲染语义，与 processFullConversation 相同）
    reset_long_term_states();
    reset_short_term_states();
    g_think_start_tag.clear();
    g_think_end_tag.clear();
    g_think_starts_inside = false;

    // 组装消息序列（system 置首；会话消息从 OpenAI 格式 JSON 解析，含 tool_calls/tool 结果）
    std::vector<common_chat_msg> msgs;
    if (jsystem_prompt != nullptr) {
        const auto *sys = env->GetStringUTFChars(jsystem_prompt, nullptr);
        if (sys != nullptr && sys[0] != '\0') {
            common_chat_msg sys_msg;
            sys_msg.role = ROLE_SYSTEM;
            sys_msg.content = sys;
            msgs.push_back(std::move(sys_msg));
        }
        if (sys != nullptr) { env->ReleaseStringUTFChars(jsystem_prompt, sys); }
    }

    // 解析消息数组：解析失败按无消息处理（返回 1，Kotlin 侧映射本地异常不重试）
    {
        const auto *messages_json = env->GetStringUTFChars(jmessages_json, nullptr);
        bool parsed_ok = false;
        try {
            const auto parsed = common_json::parse(messages_json ? messages_json : "[]");
            if (!parsed.is_discarded() && parsed.is_array()) {
                auto conversation = common_chat_msgs_parse_oaicompat(parsed);
                for (auto &m : conversation) {
                    if (m.role != ROLE_SYSTEM) { msgs.push_back(std::move(m)); }
                }
                parsed_ok = true;
            }
        } catch (const std::exception &e) {
            LOGw("%s: messages parse failed: %s", __func__, e.what());
        } catch (...) {
            LOGw("%s: messages parse failed (unknown)", __func__);
        }
        if (messages_json != nullptr) { env->ReleaseStringUTFChars(jmessages_json, messages_json); }
        if (!parsed_ok) { return 1; }
    }
    if (msgs.empty()) { return 1; }

    // 解析工具声明数组（解析失败按无工具处理——模型退化为纯文本回复，不崩）
    std::vector<common_chat_tool> tools;
    if (jtools_json != nullptr) {
        const auto *tools_json = env->GetStringUTFChars(jtools_json, nullptr);
        try {
            const auto parsed = common_json::parse(tools_json ? tools_json : "[]");
            if (!parsed.is_discarded() && parsed.is_array()) {
                tools = common_chat_tools_parse_oaicompat(parsed);
            }
        } catch (const std::exception &e) {
            LOGw("%s: tools parse failed: %s", __func__, e.what());
            tools.clear();
        } catch (...) {
            LOGw("%s: tools parse failed (unknown)", __func__);
            tools.clear();
        }
        if (tools_json != nullptr) { env->ReleaseStringUTFChars(jtools_json, tools_json); }
    }

    // 渲染：优先 jinja + tools 透传（minja 原生支持）；失败回退纯文本 + 工具清单文本。
    std::string formatted;
    bool rendered = false;
    try {
        common_chat_templates_inputs inputs;
        inputs.messages = msgs;
        inputs.add_generation_prompt = true;
        inputs.use_jinja = true;
        inputs.tools = tools;
        auto params = common_chat_templates_apply(g_chat_templates.get(), inputs);
        formatted = params.prompt.str();
        if (!formatted.empty()) {
            g_think_start_tag = params.thinking_start_tag;
            if (params.thinking_end_tags.empty()) {
                g_think_end_tag.clear();
            } else {
                g_think_end_tag = params.thinking_end_tags.front();
            }
            update_think_prefill(formatted);
            rendered = true;
        }
    } catch (const std::exception &e) {
        LOGw("%s: jinja render with tools failed (%s), fallback to plain text", __func__, e.what());
    } catch (...) {
        LOGw("%s: jinja render with tools failed (unknown), fallback to plain text", __func__);
    }
    if (!rendered) {
        g_think_start_tag.clear();
        g_think_end_tag.clear();
        // 纯文本兜底：工具清单追加到 system（msgs[0]），逐条 format_single 增量渲染
        const std::string tools_text = tools_as_plain_text(tools);
        if (!tools_text.empty() && !msgs.empty() && msgs.front().role == ROLE_SYSTEM) {
            msgs.front().content += tools_text;
        }
        std::vector<common_chat_msg> past;
        for (size_t i = 0; i < msgs.size(); ++i) {
            const bool add_ass = (i == msgs.size() - 1);  // 末条补 generation prompt
            formatted += common_chat_format_single(
                    g_chat_templates.get(), past, msgs[i], add_ass, /* use_jinja */ false);
            past.push_back(msgs[i]);
        }
    }
    // 渲染产物为空且无显式模板 → 兜底纯文本拼接（与 processFullConversation 同款）
    if (formatted.empty()) {
        for (const auto &m : msgs) {
            formatted += m.role;
            formatted += ": ";
            formatted += m.content;
            formatted += "\n";
        }
    }

    return prefill_and_arm(formatted, n_predict);
}

/* 全量对话渲染 + 预填充。
 * 返回值：0 成功 / 1 无模型或上下文未初始化 / 2 token 超出上下文 / 3 decode 失败。
 * roles/contents 与 Kotlin 侧 List<String> 一一对应（已过滤 system 角色，system 单独传）。
 */
extern "C"
JNIEXPORT jint JNICALL
Java_com_bamboomosaic_llmchat_core_localllm_nativebridge_LlamaNative_processFullConversation(
        JNIEnv *env,
        jobject /*unused*/,
        jstring jsystem_prompt,
        jobjectArray jroles,
        jobjectArray jcontents,
        jint n_predict) {
    if (!g_model || !g_context) { return 1; }

    // 重置长短期状态（KV 与内部 chat_msgs 全清——每轮全量重渲染的语义基础）
    reset_long_term_states();
    reset_short_term_states();
    g_think_start_tag.clear();
    g_think_end_tag.clear();
    g_think_starts_inside = false;

    // 组装消息序列（system 置首）
    std::vector<common_chat_msg> msgs;
    if (jsystem_prompt != nullptr) {
        const auto *sys = env->GetStringUTFChars(jsystem_prompt, nullptr);
        if (sys != nullptr && sys[0] != '\0') {
            common_chat_msg sys_msg;
            sys_msg.role = ROLE_SYSTEM;
            sys_msg.content = sys;
            msgs.push_back(std::move(sys_msg));
        }
        if (sys != nullptr) { env->ReleaseStringUTFChars(jsystem_prompt, sys); }
    }
    const jsize n_msgs = env->GetArrayLength(jroles);
    for (jsize i = 0; i < n_msgs; ++i) {
        auto *jrole = (jstring) env->GetObjectArrayElement(jroles, (jsize) i);
        auto *jcontent = (jstring) env->GetObjectArrayElement(jcontents, (jsize) i);
        const auto *role = env->GetStringUTFChars(jrole, nullptr);
        const auto *content = env->GetStringUTFChars(jcontent, nullptr);
        common_chat_msg msg;
        msg.role = role ? role : ROLE_USER;
        msg.content = content ? content : "";
        if (msg.role != ROLE_SYSTEM) { msgs.push_back(std::move(msg)); }
        if (role != nullptr) { env->ReleaseStringUTFChars(jrole, role); }
        if (content != nullptr) { env->ReleaseStringUTFChars(jcontent, content); }
        env->DeleteLocalRef(jrole);
        env->DeleteLocalRef(jcontent);
    }
    if (msgs.empty()) { return 1; }

    // 渲染：优先 jinja（GGUF 自带模板，支持 thinking 标签提取）；
    // 异常时回退增量 format_single 链（use_jinja=false 老路径）。
    std::string formatted;
    bool rendered = false;
    try {
        common_chat_templates_inputs inputs;
        inputs.messages = msgs;
        inputs.add_generation_prompt = true;
        inputs.use_jinja = true;
        auto params = common_chat_templates_apply(g_chat_templates.get(), inputs);
        formatted = params.prompt.str();
        if (!formatted.empty()) {
            g_think_start_tag = params.thinking_start_tag;
            if (params.thinking_end_tags.empty()) {
                g_think_end_tag.clear();
            } else {
                g_think_end_tag = params.thinking_end_tags.front();
            }
            update_think_prefill(formatted);
            rendered = true;
        }
    } catch (const std::exception &e) {
        LOGw("%s: jinja render failed (%s), fallback to incremental", __func__, e.what());
    } catch (...) {
        LOGw("%s: jinja render failed (unknown), fallback to incremental", __func__);
    }
    if (!rendered) {
        g_think_start_tag.clear();
        g_think_end_tag.clear();
        // 增量链：逐条 format_single（与上游 system/user 路径同机制）
        std::vector<common_chat_msg> past;
        for (size_t i = 0; i < msgs.size(); ++i) {
            const bool add_ass = (i == msgs.size() - 1);  // 末条补 generation prompt
            formatted += common_chat_format_single(
                    g_chat_templates.get(), past, msgs[i], add_ass, /* use_jinja */ false);
            past.push_back(msgs[i]);
        }
    }

    // 渲染产物为空且无显式模板 → 兜底纯文本拼接（保证任何模型至少能跑通普通对话）
    if (formatted.empty()) {
        for (const auto &m : msgs) {
            formatted += m.role;
            formatted += ": ";
            formatted += m.content;
            formatted += "\n";
        }
    }

    // 63 轮适配：token 化 + 预填充 + 位置推进收敛到共用尾部（行为与原内联实现一致）
    return prefill_and_arm(formatted, n_predict);
}
