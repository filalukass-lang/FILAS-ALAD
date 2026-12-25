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

jstring to_java(JNIEnv* env, const std::string& value);

bool set_batch(llama_batch_ext* batch, const llama_token* tokens, int32_t count, llama_pos start_position = 0) {
    if (!batch || !tokens || count <= 0) return false;
    llama_batch_ext_clear(batch);
    for (int32_t i = 0; i < count; ++i) {
        const int32_t index = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (index < 0) return false;
        const llama_pos position = start_position + i;
        llama_batch_ext_set_pos(batch, index, &position);
    }
    llama_batch_ext_set_output_logits(batch, count - 1, true);
    return true;
}

jstring error_to_java(JNIEnv* env, const std::string& code) {
    return to_java(env, "[[VOXO_EUROLLM_ERROR:" + code + "]]");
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
        JNIEnv* env, jobject, jlong handle, jstring prompt, jint max_tokens, jobject partial_sink) {
    auto* engine = reinterpret_cast<Engine*>(handle);
    if (!engine || !prompt) return error_to_java(env, "native handle or prompt is missing");

    const char* prompt_chars = env->GetStringUTFChars(prompt, nullptr);
    if (!prompt_chars) return error_to_java(env, "could not read prompt from Java");
    const std::string input(prompt_chars);
    env->ReleaseStringUTFChars(prompt, prompt_chars);
    if (input.empty()) return error_to_java(env, "prompt is empty");

    jmethodID emit_partial = nullptr;
    if (partial_sink) {
        jclass sink_class = env->GetObjectClass(partial_sink);
        if (sink_class) {
            emit_partial = env->GetMethodID(sink_class, "emit", "(Ljava/lang/String;)V");
            env->DeleteLocalRef(sink_class);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                emit_partial = nullptr;
            }
        }
    }

    std::lock_guard<std::mutex> lock(engine->mutex);
    engine->cancelled.store(false, std::memory_order_relaxed);

    // Every subtitle is a separate translation request. Clear the decoder's KV
    // memory before replaying tokens from position zero; otherwise old utterances
    // occupy the cache and later requests can fail with "no KV slot" or condition
    // generation on unrelated prior tokens.
    llama_memory_clear(llama_get_memory(engine->context), true);

    const int32_t needed = -llama_tokenize(
        engine->vocab, input.c_str(), (int32_t) input.size(), nullptr, 0, true, true);
    if (needed <= 0 || needed > 1400) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "Prompt token count rejected: %d", needed);
        return error_to_java(env, "tokenized prompt length is invalid: " + std::to_string(needed));
    }

    std::vector<llama_token> prompt_tokens((size_t) needed);
    const int32_t tokenized = llama_tokenize(
        engine->vocab, input.c_str(), (int32_t) input.size(),
        prompt_tokens.data(), (int32_t) prompt_tokens.size(), true, true);
    if (tokenized < 0) return error_to_java(env, "prompt tokenization failed: " + std::to_string(tokenized));

    llama_batch_ext* batch = llama_batch_ext_init(engine->context);
    if (!batch) return error_to_java(env, "could not allocate llama batch");

    llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
    llama_sampler* sampler = llama_sampler_chain_init(sampler_params);
    if (!sampler) {
        llama_batch_ext_free(batch);
        return error_to_java(env, "could not allocate greedy sampler");
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_greedy());

    std::string output;
    size_t last_partial_size = 0;
    bool ok = true;
    if (!set_batch(batch, prompt_tokens.data(), tokenized)) {
        llama_sampler_free(sampler);
        llama_batch_ext_free(batch);
        return error_to_java(env, "could not prepare prompt batch");
    }
    int32_t n_tokens = tokenized;
    int32_t position = 0;
    const int32_t context_limit = (int32_t) llama_n_ctx(engine->context);
    const int32_t available_tokens = std::max(1, context_limit - tokenized - 1);
    const int32_t limit = std::max(1, std::min({220, (int) max_tokens, available_tokens}));
    int32_t first_process_status = 0;
    int32_t first_sampled_token = -1;

    for (int32_t generated = 0; generated < limit; ++generated) {
        const int32_t process_status = llama_process(engine->context, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (process_status != 0) {
            first_process_status = process_status;
            ok = false;
            break;
        }
        position += n_tokens;
        const llama_token token = llama_sampler_sample(sampler, engine->context, -1);
        if (generated == 0) first_sampled_token = (int32_t) token;
        if (llama_vocab_is_eog(engine->vocab, token)) break;

        char piece[1024];
        const int32_t piece_size = llama_token_to_piece(
            engine->vocab, token, piece, (int32_t) sizeof(piece), 0, true);
        if (piece_size < 0 || piece_size >= (int32_t) sizeof(piece)) {
            ok = false;
            first_process_status = piece_size;
            break;
        }
        output.append(piece, (size_t) piece_size);

        // Publish only cumulative text at word/punctuation boundaries. The UI can
        // render a growing subtitle while the native decoder completes the sentence.
        const bool reached_word_boundary =
            piece_size > 0 && std::string(piece, (size_t) piece_size).find_first_of(" \\t\\r\\n.,!?;:") != std::string::npos;
        if (emit_partial && reached_word_boundary && output.size() > last_partial_size) {
            jstring partial_text = to_java(env, output);
            if (partial_text) {
                env->CallVoidMethod(partial_sink, emit_partial, partial_text);
                env->DeleteLocalRef(partial_text);
                if (env->ExceptionCheck()) {
                    __android_log_write(ANDROID_LOG_WARN, TAG, "Partial subtitle callback failed; continuing native inference");
                    env->ExceptionClear();
                } else {
                    last_partial_size = output.size();
                }
            }
        }

        if (!set_batch(batch, &token, 1, position)) {
            ok = false;
            first_process_status = -9001;
            break;
        }
        n_tokens = 1;
    }

    llama_sampler_free(sampler);
    llama_batch_ext_free(batch);
    if (!ok) {
        const std::string code = "inference failed, llama_process/piece status=" + std::to_string(first_process_status);
        __android_log_print(ANDROID_LOG_ERROR, TAG, "%s", code.c_str());
        return error_to_java(env, code);
    }
    if (output.empty()) {
        const std::string code = "model emitted EOS before any text (first token=" +
            std::to_string(first_sampled_token) + "). Check that the selected file is EuroLLM-1.7B-Instruct Q4_K_M.";
        __android_log_print(ANDROID_LOG_ERROR, TAG, "%s", code.c_str());
        return error_to_java(env, code);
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
