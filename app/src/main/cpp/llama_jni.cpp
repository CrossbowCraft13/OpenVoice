// JNI bridge between LlamaEngine.kt and llama.cpp.
#include <jni.h>

#include <algorithm>
#include <atomic>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "llama.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "OpenVoice", __VA_ARGS__)
#else
#include <cstdio>
#define LOGW(...) (fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#endif

namespace {

struct Engine {
    llama_model * model = nullptr;
    llama_context * context = nullptr;
    std::string chat_template;
    std::vector<llama_token> seen;  // What the context holds, so that a conversation is not read again from the start.
    std::atomic<bool> cancelled{false};

    ~Engine() {
        if (context) llama_free(context);
        if (model) llama_model_free(model);
    }
};

std::string to_string(JNIEnv * env, jbyteArray bytes) {
    std::string out(env->GetArrayLength(bytes), '\0');
    env->GetByteArrayRegion(bytes, 0, (jsize) out.size(), reinterpret_cast<jbyte *>(&out[0]));
    return out;
}

void quiet_log(ggml_log_level level, const char * text, void *) {
    if (level >= GGML_LOG_LEVEL_ERROR && level != GGML_LOG_LEVEL_CONT) LOGW("%s", text);
}

std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & text) {
    int count = -llama_tokenize(vocab, text.data(), (int) text.size(), nullptr, 0, true, true);
    std::vector<llama_token> tokens(std::max(count, 0));
    if (count > 0) llama_tokenize(vocab, text.data(), (int) text.size(), tokens.data(), count, true, true);
    return tokens;
}

}  // namespace

#define JNI_FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_io_github_crossbowcraft13_openvoice_llm_LlamaEngine_##name

JNI_FN(void, nativeStart)(JNIEnv * env, jclass, jbyteArray library_dir) {
    llama_log_set(quiet_log, nullptr);
    ggml_backend_load_all_from_path(to_string(env, library_dir).c_str());
    llama_backend_init();
}

JNI_FN(jlong, nativeLoad)(JNIEnv * env, jclass, jbyteArray path, jint context_size, jint threads) {
    if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) == nullptr) {
        LOGW("No CPU backend could be loaded");
        return 0;
    }
    auto * engine = new Engine();
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    engine->model = llama_model_load_from_file(to_string(env, path).c_str(), mp);
    if (engine->model) {
        llama_context_params cp = llama_context_default_params();
        // Each token keeps two vectors of 16-bit numbers per layer. Large models only get half the context.
        const int64_t per_token = 4LL * llama_model_n_layer(engine->model) * llama_model_n_head_kv(engine->model) *
            llama_model_n_embd(engine->model) / std::max(1, llama_model_n_head(engine->model));
        if (per_token * context_size > 160LL * 1024 * 1024) context_size /= 2;
        cp.n_ctx = std::min<uint32_t>(context_size, llama_model_n_ctx_train(engine->model));
        cp.n_batch = 256;
        cp.n_ubatch = 256;
        cp.n_threads = threads;
        cp.n_threads_batch = threads;
        cp.abort_callback = [](void * data) { return static_cast<Engine *>(data)->cancelled.load(); };
        cp.abort_callback_data = engine;
        engine->context = llama_init_from_model(engine->model, cp);
    }
    if (!engine->context) {
        delete engine;
        return 0;
    }
    const char * tmpl = llama_model_chat_template(engine->model, nullptr);
    engine->chat_template = tmpl ? tmpl : "chatml";
    return reinterpret_cast<jlong>(engine);
}

JNI_FN(void, nativeCancel)(JNIEnv *, jclass, jlong handle) {
    reinterpret_cast<Engine *>(handle)->cancelled = true;
}

JNI_FN(void, nativeFree)(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Engine *>(handle);
}

// Streams the reply to sink.onBytes(byte[]). Bytes, because one character can span two tokens.
// Returns the number of tokens written, -1 when the prompt does not fit, or -2 on failure.
JNI_FN(jint, nativeChat)(JNIEnv * env, jclass, jlong handle, jobjectArray roles, jobjectArray contents,
                         jint max_tokens, jfloat temperature, jobject sink) {
    auto * engine = reinterpret_cast<Engine *>(handle);
    engine->cancelled = false;
    const llama_vocab * vocab = llama_model_get_vocab(engine->model);

    const jsize count = env->GetArrayLength(roles);
    std::vector<std::string> text;
    text.reserve(count * 2);
    std::vector<llama_chat_message> messages;
    for (jsize i = 0; i < count; i++) {
        auto role = (jbyteArray) env->GetObjectArrayElement(roles, i);
        auto content = (jbyteArray) env->GetObjectArrayElement(contents, i);
        text.push_back(to_string(env, role));
        text.push_back(to_string(env, content));
        messages.push_back({text[i * 2].c_str(), text[i * 2 + 1].c_str()});
        env->DeleteLocalRef(role);
        env->DeleteLocalRef(content);
    }

    std::string prompt;
    const char * tmpl = engine->chat_template.c_str();
    int size = llama_chat_apply_template(tmpl, messages.data(), messages.size(), true, nullptr, 0);
    if (size < 0) {  // A template llama.cpp does not know. ChatML is the most widely understood.
        tmpl = "chatml";
        size = llama_chat_apply_template(tmpl, messages.data(), messages.size(), true, nullptr, 0);
    }
    if (size < 0) return -2;
    prompt.resize(size + 1);
    llama_chat_apply_template(tmpl, messages.data(), messages.size(), true, &prompt[0], (int) prompt.size());
    prompt.resize(size);

    std::vector<llama_token> tokens = tokenize(vocab, prompt);
    const int context_size = (int) llama_n_ctx(engine->context);
    if (tokens.empty()) return -2;
    if ((int) tokens.size() + 32 > context_size) return -1;
    max_tokens = std::min(max_tokens, context_size - (int) tokens.size());

    // Keep what the last call already read. At least one token has to be read again to get an answer.
    std::vector<llama_token> before;
    before.swap(engine->seen);  // Stays empty if anything goes wrong below.
    size_t same = 0;
    while (same < before.size() && same + 1 < tokens.size() && before[same] == tokens[same]) same++;
    llama_memory_t memory = llama_get_memory(engine->context);
    if (same == 0 || !llama_memory_seq_rm(memory, 0, (llama_pos) same, -1)) {  // Some kinds of models can't go back partway.
        llama_memory_clear(memory, true);
        same = 0;
    }
    const int batch = (int) llama_n_batch(engine->context);
    for (size_t at = same; at < tokens.size(); at += batch) {
        int n = std::min<int>(batch, (int) (tokens.size() - at));
        if (llama_decode(engine->context, llama_batch_get_one(tokens.data() + at, n)) != 0) {
            return engine->cancelled ? 0 : -2;
        }
    }

    llama_sampler * sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    jmethodID on_bytes = env->GetMethodID(env->GetObjectClass(sink), "onBytes", "([B)V");
    int written = 0;
    bool intact = true;
    while (written < max_tokens && !engine->cancelled) {
        llama_token token = llama_sampler_sample(sampler, engine->context, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        char piece[256];
        int n = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
        if (n > 0) {
            jbyteArray bytes = env->NewByteArray(n);
            env->SetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte *>(piece));
            env->CallVoidMethod(sink, on_bytes, bytes);
            env->DeleteLocalRef(bytes);
            if (env->ExceptionCheck()) break;
        }
        written++;
        if (llama_decode(engine->context, llama_batch_get_one(&token, 1)) != 0) {
            intact = false;
            break;
        }
        tokens.push_back(token);
    }
    if (intact) engine->seen = std::move(tokens);
    llama_sampler_free(sampler);
    return written;
}
