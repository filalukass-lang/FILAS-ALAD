#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

namespace {
constexpr const char* TAG = "VOXO-EuroLLM";
std::once_flag g_backend_once;

struct Engine {
    llama_model* model = nullptr;
    llama_context* context = nullptr;
    const llama_vocab* vocab = nullptr;
    std::mutex mutex;
    std::atomic<bool> cancelled{false};

    ~Engine() {
        if (context) llama_free(context);
        if (model) llama_model_free(model);
    }
};

bool should_abort_inference(void* user_data) {
    auto* engine = static_cast<Engine*>(user_data);
    return engine->cancelled.load(std::memory_order_relaxed);
}

void set_batch(llama_batch_ext* batch, const llama_token* tokens, int32_t count) {
    llama_batch_ext_clear(batch);
    for (int32_t i = 0; i < count; ++i) {
        const int32_t index = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (index < 0) return;
        const llama_pos position = i;
        llama_batch_ext_set_pos(batch, index, &position);
    }
    llama_batch_ext_set_output_logits(batch, count - 1, true);
}

jstring to_java(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_alad_app_offline_EuroLlmBridge_load(
        JNIEnv* env, jobject, jstring library_dir, jstring model_path, jint thread_count) {
    const char* dir_chars = env->GetStringUTFChars(library_dir, nullptr);
    const char* path_chars = env->GetStringUTFChars(model_path, nullptr);
    if (!dir_chars || !path_chars) {
        if (dir_chars) env->ReleaseStringUTFChars(library_dir, dir_chars);
        if (path_chars) env->ReleaseStringUTFChars(model_path, path_chars);
        return 0;
    }
    const std::string lib_dir(dir_chars);
    const std::string path(path_chars);
    env->ReleaseStringUTFChars(library_dir, dir_chars);
    env->ReleaseStringUTFChars(model_path, path_chars);

    try {
        std::call_once(g_backend_once, [&] {
            llama_backend_init();
            ggml_backend_load_all_from_path(lib_dir.c_str());
        });

        auto engine = std::make_unique<Engine>();
        llama_model_params model_params = llama_model_default_params();
        model_params.n_gpu_layers = 0;
        engine->model = llama_model_load_from_file(path.c_str(), model_params);
        if (!engine->model) {
            __android_log_print(ANDROID_LOG_ERROR, TAG, "Cannot load EuroLLM model: %s", path.c_str());
            return 0;
        }

        llama_context_params context_params = llama_context_default_params();
        context_params.n_ctx = 2048;
        context_params.n_batch = 1536;
        context_params.n_ubatch = 256;
        context_params.n_threads = std::max(2, std::min(4, (int) thread_count));
        context_params.n_threads_batch = context_params.n_threads;
        engine->context = llama_init_from_model(engine->model, context_params);
        if (!engine->context) {
            __android_log_write(ANDROID_LOG_ERROR, TAG, "Cannot create EuroLLM context");
            return 0;
        }
        engine->vocab = llama_model_get_vocab(engine->model);
        llama_set_abort_callback(engine->context, should_abort_inference, engine.get());
        return reinterpret_cast<jlong>(engine.release());
    } catch (const std::exception& e) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "EuroLLM load exception: %s", e.what());
    } catch (...) {
        __android_log_write(ANDROID_LOG_ERROR, TAG, "Unknown EuroLLM load exception");
    }
    return 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_alad_app_offline_EuroLlmBridge_translate(
        JNIEnv* env, jobject, jlong handle, jstring prompt, jint max_tokens) {
    auto* engine = reinterpret_cast<Engine*>(handle);
    if (!engine || !prompt) return to_java(env, "");

    const char* prompt_chars = env->GetStringUTFChars(prompt, nullptr);
    if (!prompt_chars) return nullptr;
    const std::string input(prompt_chars);
    env->ReleaseStringUTFChars(prompt, prompt_chars);
    if (input.empty()) return to_java(env, "");

    std::lock_guard<std::mutex> lock(engine->mutex);
    engine->cancelled.store(false, std::memory_order_relaxed);
    const int32_t needed = -llama_tokenize(
        engine->vocab, input.c_str(), (int32_t) input.size(), nullptr, 0, true, true);
    if (needed <= 0 || needed > 1400) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "Prompt token count rejected: %d", needed);
        return to_java(env, "");
    }

    std::vector<llama_token> prompt_tokens((size_t) needed);
    const int32_t tokenized = llama_tokenize(
        engine->vocab, input.c_str(), (int32_t) input.size(),
        prompt_tokens.data(), (int32_t) prompt_tokens.size(), true, true);
    if (tokenized < 0) return to_java(env, "");

    llama_batch_ext* batch = llama_batch_ext_init(engine->context);
    if (!batch) return to_java(env, "");

    llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
    llama_sampler* sampler = llama_sampler_chain_init(sampler_params);
    if (!sampler) {
        llama_batch_ext_free(batch);
        return to_java(env, "");
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_greedy());

    std::string output;
    bool ok = true;
    set_batch(batch, prompt_tokens.data(), tokenized);
    int32_t n_tokens = tokenized;
    int32_t position = 0;
    const int32_t limit = std::max(16, std::min(220, (int) max_tokens));

    for (int32_t generated = 0; generated < limit; ++generated) {
        if (llama_process(engine->context, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            ok = false;
            break;
        }
        position += n_tokens;
        const llama_token token = llama_sampler_sample(sampler, engine->context, -1);
        if (llama_vocab_is_eog(engine->vocab, token)) break;

        char piece[1024];
        const int32_t piece_size = llama_token_to_piece(
            engine->vocab, token, piece, (int32_t) sizeof(piece), 0, true);
        if (piece_size < 0 || piece_size >= (int32_t) sizeof(piece)) {
            ok = false;
            break;
        }
        output.append(piece, (size_t) piece_size);

        llama_batch_ext_clear(batch);
        const int32_t index = llama_batch_ext_add_token(batch, 0, token);
        if (index < 0) {
            ok = false;
            break;
        }
        const llama_pos next_position = position;
        llama_batch_ext_set_pos(batch, index, &next_position);
        llama_batch_ext_set_output_logits(batch, index, true);
        n_tokens = 1;
    }

    llama_sampler_free(sampler);
    llama_batch_ext_free(batch);
    if (!ok) {
        __android_log_write(ANDROID_LOG_WARN, TAG, "EuroLLM inference failed");
        return to_java(env, "");
    }
    return to_java(env, output);
}

extern "C" JNIEXPORT void JNICALL
Java_com_alad_app_offline_EuroLlmBridge_cancel(JNIEnv*, jobject, jlong handle) {
    auto* engine = reinterpret_cast<Engine*>(handle);
    if (engine) engine->cancelled.store(true, std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_com_alad_app_offline_EuroLlmBridge_close(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<Engine*>(handle);
}
