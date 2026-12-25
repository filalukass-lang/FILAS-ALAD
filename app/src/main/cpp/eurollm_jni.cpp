#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <memory>
#include <mutex>
#include <new>
#include <string>
#include <vector>

#include "llama.h"

namespace {
constexpr const char* TAG = "VOXO-EuroLLM";
std::once_flag g_backend_once;
jclass g_string_class = nullptr;
jmethodID g_string_ctor = nullptr;
jstring g_utf8_encoding = nullptr;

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

size_t valid_utf8_prefix_size(const std::string& value) {
    size_t i = 0;
    while (i < value.size()) {
        const unsigned char c = static_cast<unsigned char>(value[i]);
        size_t width = 0;
        if (c <= 0x7F) width = 1;
        else if (c >= 0xC2 && c <= 0xDF) width = 2;
        else if (c >= 0xE0 && c <= 0xEF) width = 3;
        else if (c >= 0xF0 && c <= 0xF4) width = 4;
        else return i;

        if (i + width > value.size()) return i;
        for (size_t j = 1; j < width; ++j) {
            const unsigned char next = static_cast<unsigned char>(value[i + j]);
            if ((next & 0xC0) != 0x80) return i;
        }
        if (width == 3) {
            const unsigned char second = static_cast<unsigned char>(value[i + 1]);
            if ((c == 0xE0 && second < 0xA0) || (c == 0xED && second >= 0xA0)) return i;
        } else if (width == 4) {
            const unsigned char second = static_cast<unsigned char>(value[i + 1]);
            if ((c == 0xF0 && second < 0x90) || (c == 0xF4 && second >= 0x90)) return i;
        }
        i += width;
    }
    return i;
}

jstring to_java(JNIEnv* env, const std::string& value) {
    if (!g_string_class || !g_string_ctor || !g_utf8_encoding) return nullptr;
    const size_t valid_size = valid_utf8_prefix_size(value);
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(valid_size));
    if (!bytes) return nullptr;
    if (valid_size > 0) {
        env->SetByteArrayRegion(
            bytes, 0, static_cast<jsize>(valid_size),
            reinterpret_cast<const jbyte*>(value.data())
        );
    }
    auto result = static_cast<jstring>(env->NewObject(g_string_class, g_string_ctor, bytes, g_utf8_encoding));
    env->DeleteLocalRef(bytes);
    return result;
}
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || !env) {
        return JNI_ERR;
    }

    jclass local_string_class = env->FindClass("java/lang/String");
    if (!local_string_class) return JNI_ERR;
    g_string_class = static_cast<jclass>(env->NewGlobalRef(local_string_class));
    env->DeleteLocalRef(local_string_class);
    if (!g_string_class) return JNI_ERR;

    g_string_ctor = env->GetMethodID(g_string_class, "<init>", "([BLjava/lang/String;)V");
    jstring local_encoding = env->NewStringUTF("UTF-8");
    if (!g_string_ctor || !local_encoding) return JNI_ERR;
    g_utf8_encoding = static_cast<jstring>(env->NewGlobalRef(local_encoding));
    env->DeleteLocalRef(local_encoding);
    if (!g_utf8_encoding) return JNI_ERR;

    __android_log_write(ANDROID_LOG_INFO, TAG, "EuroLLM JNI initialized with strict UTF-8 conversion");
    return JNI_VERSION_1_6;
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
        model_params.load_mode = LLAMA_LOAD_MODE_MMAP;
        // Avoid allocating extra repacked CPU weight buffers on a memory-constrained phone.
        model_params.use_extra_bufts = false;
        engine->model = llama_model_load_from_file(path.c_str(), model_params);
        if (!engine->model) {
            __android_log_print(ANDROID_LOG_ERROR, TAG, "Cannot load EuroLLM model: %s", path.c_str());
            return 0;
        }

        llama_context_params context_params = llama_context_default_params();
        // Subtitle requests are short. A 1024-token context and smaller batches
        // dramatically reduce transient native memory while leaving ample room for
        // the compact translation prompt and a complete spoken line.
        context_params.n_ctx = 1024;
        context_params.n_batch = 512;
        context_params.n_ubatch = 128;
        context_params.n_threads = std::max(2, std::min(3, (int) thread_count));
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
    try {
        auto* engine = reinterpret_cast<Engine*>(handle);
        if (!engine || !prompt) return error_to_java(env, "native handle or prompt is missing");

        const char* prompt_chars = env->GetStringUTFChars(prompt, nullptr);
        if (!prompt_chars) {
            // The VM normally leaves OutOfMemoryError pending in this case.
            if (env->ExceptionCheck()) return nullptr;
            return error_to_java(env, "could not read prompt from Java");
        }

        std::string input;
        try {
            input.assign(prompt_chars);
        } catch (...) {
            env->ReleaseStringUTFChars(prompt, prompt_chars);
            throw;
        }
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

        // Each subtitle is an independent translation request. Clear the KV cache
        // before replaying tokens from position zero and wait for the CPU backend.
        llama_memory_clear(llama_get_memory(engine->context), true);
        llama_synchronize(engine->context);

        const int32_t needed = -llama_tokenize(
            engine->vocab, input.c_str(), (int32_t) input.size(), nullptr, 0, true, true);
        if (needed <= 0 || needed > 448) {
            __android_log_print(ANDROID_LOG_WARN, TAG, "Prompt token count rejected: %d", needed);
            return error_to_java(env, "translation prompt is too long for the mobile context (" +
                std::to_string(needed) + " tokens; maximum 448)");
        }

        std::vector<llama_token> prompt_tokens((size_t) needed);
        const int32_t tokenized = llama_tokenize(
            engine->vocab, input.c_str(), (int32_t) input.size(),
            prompt_tokens.data(), (int32_t) prompt_tokens.size(), true, true);
        if (tokenized < 0) {
            return error_to_java(env, "prompt tokenization failed: " + std::to_string(tokenized));
        }

        using BatchPtr = std::unique_ptr<llama_batch_ext, decltype(&llama_batch_ext_free)>;
        BatchPtr batch(llama_batch_ext_init(engine->context), llama_batch_ext_free);
        if (!batch) return error_to_java(env, "could not allocate llama batch");

        llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
        using SamplerPtr = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>;
        SamplerPtr sampler(llama_sampler_chain_init(sampler_params), llama_sampler_free);
        if (!sampler) return error_to_java(env, "could not allocate greedy sampler");
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());

        std::string output;
        size_t last_partial_size = 0;
        bool ok = true;
        if (!set_batch(batch.get(), prompt_tokens.data(), tokenized)) {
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
            const int32_t process_status =
                llama_process(engine->context, LLAMA_PROCESS_TYPE_DECODE, batch.get());
            if (process_status != 0) {
                first_process_status = process_status;
                ok = false;
                break;
            }

            position += n_tokens;
            const llama_token token = llama_sampler_sample(sampler.get(), engine->context, -1);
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

            // Never pass a partial UTF-8 code point to Java. Publish cumulative text
            // only when the model reaches a word or punctuation boundary.
            const bool reached_word_boundary =
                piece_size > 0 &&
                std::string(piece, (size_t) piece_size).find_first_of(" \t\r\n.,!?;:") != std::string::npos;
            const size_t valid_output_size = valid_utf8_prefix_size(output);
            if (emit_partial && reached_word_boundary && valid_output_size > last_partial_size) {
                jstring partial_text = to_java(env, output.substr(0, valid_output_size));
                if (partial_text) {
                    env->CallVoidMethod(partial_sink, emit_partial, partial_text);
                    env->DeleteLocalRef(partial_text);
                    if (env->ExceptionCheck()) {
                        __android_log_write(ANDROID_LOG_WARN, TAG,
                            "Partial subtitle callback failed; continuing native inference");
                        env->ExceptionClear();
                    } else {
                        last_partial_size = valid_output_size;
                    }
                }
            }

            if (!set_batch(batch.get(), &token, 1, position)) {
                ok = false;
                first_process_status = -9001;
                break;
            }
            n_tokens = 1;
        }

        if (!ok) {
            const std::string code =
                "inference failed, llama_process/piece status=" + std::to_string(first_process_status);
            __android_log_print(ANDROID_LOG_ERROR, TAG, "%s", code.c_str());
            return error_to_java(env, code);
        }

        const size_t final_valid_size = valid_utf8_prefix_size(output);
        if (final_valid_size == 0) {
            const std::string code = output.empty()
                ? "model emitted EOS before any text (first token=" + std::to_string(first_sampled_token) +
                    "). Check that the selected file is EuroLLM-1.7B-Instruct Q4_K_M."
                : "model output did not contain a complete UTF-8 character";
            __android_log_print(ANDROID_LOG_ERROR, TAG, "%s", code.c_str());
            return error_to_java(env, code);
        }

        output.resize(final_valid_size);
        return to_java(env, output);
    } catch (const std::bad_alloc& error) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "EuroLLM native allocation failed: %s", error.what());
        if (env->ExceptionCheck()) return nullptr;
        return error_to_java(env, "nedostatek paměti při generování překladu EuroLLM");
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "EuroLLM native inference exception: %s", error.what());
        if (env->ExceptionCheck()) return nullptr;
        return error_to_java(env, std::string("native inference exception: ") + error.what());
    } catch (...) {
        __android_log_write(ANDROID_LOG_ERROR, TAG, "Unknown EuroLLM native inference exception");
        if (env->ExceptionCheck()) return nullptr;
        return error_to_java(env, "unknown native inference exception");
    }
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
