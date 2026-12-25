// JNI bridge between com.alad.app.offline.NativeBridge and the voxnexus-mt C API.
//
// Classes, constructors and methods used from here are looked up once in JNI_OnLoad and kept by
// app/proguard-rules.pro, so R8 can neither remove nor rename them.

#include <android/log.h>
#include <jni.h>
#include <pthread.h>
#include <unistd.h>

#include <cstdio>
#include <cstring>
#include <exception>
#include <fstream>
#include <mutex>
#include <string>

#include "ggml-backend.h"
#include "ggml.h"
#include "voxnexus-mt.h"

namespace {

constexpr const char * TAG = "voxnexus-mt";

// ---------------------------------------------------------------------------------------------
// logging: the engine writes its log to stderr, which logcat does not show, so stderr is piped
// into logcat line by line.

void * stderr_pump(void * arg) {
    const int fd = (int) (intptr_t) arg;
    FILE * in = fdopen(fd, "r");
    if (!in) {
        return nullptr;
    }
    char line[2048];
    while (fgets(line, sizeof(line), in)) {
        size_t n = strlen(line);
        while (n > 0 && (line[n - 1] == '\n' || line[n - 1] == '\r')) {
            line[--n] = '\0';
        }
        if (n > 0) {
            __android_log_write(ANDROID_LOG_INFO, TAG, line);
        }
    }
    fclose(in);
    return nullptr;
}

void redirect_stderr_to_logcat() {
    int fds[2];
    if (pipe(fds) != 0) {
        return;
    }
    setvbuf(stderr, nullptr, _IOLBF, 0);
    dup2(fds[1], STDERR_FILENO);
    close(fds[1]);
    pthread_t thread;
    if (pthread_create(&thread, nullptr, stderr_pump, (void *) (intptr_t) fds[0]) == 0) {
        pthread_detach(thread);
    }
}

// Only in effect while the CPU backends are loaded: voxnexus_mt_init() installs the engine's own logger.
void ggml_log_to_logcat(enum ggml_log_level level, const char * text, void * /*user_data*/) {
    int prio = ANDROID_LOG_INFO;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: prio = ANDROID_LOG_ERROR; break;
        case GGML_LOG_LEVEL_WARN:  prio = ANDROID_LOG_WARN;  break;
        case GGML_LOG_LEVEL_DEBUG: prio = ANDROID_LOG_DEBUG; break;
        default: break;
    }
    __android_log_write(prio, TAG, text);
}

// ---------------------------------------------------------------------------------------------
// backends: GGML_BACKEND_DL builds one CPU backend per architecture level. ggml's default search
// looks next to the executable (/system/bin/app_process64), so the app passes nativeLibraryDir.

std::once_flag g_backends_once;
std::string    g_cpu_variant = "unknown";

std::string loaded_cpu_variant() {
    std::ifstream maps("/proc/self/maps");
    std::string line;
    const std::string key = "libggml-cpu-";
    while (std::getline(maps, line)) {
        const size_t pos = line.find(key);
        if (pos == std::string::npos) {
            continue;
        }
        const size_t start = pos + key.size();
        const size_t end   = line.find(".so", start);
        if (end != std::string::npos) {
            return line.substr(start, end - start);
        }
    }
    return "unknown";
}

// ---------------------------------------------------------------------------------------------
// JNI references, resolved once in JNI_OnLoad

struct jni_refs {
    jclass    string_class;
    jmethodID string_from_bytes;   // String(byte[], String)
    jmethodID string_get_bytes;    // byte[] String.getBytes(String)
    jstring   utf8;                // "UTF-8"
    jclass    result_class;
    jmethodID result_ctor;
    jclass    error_class;
    jmethodID error_ctor;
    jmethodID on_partial;          // boolean PartialListener.onPartial(String)
};

jni_refs g_refs{};

jclass global_class(JNIEnv * env, const char * name) {
    jclass local = env->FindClass(name);
    if (!local) {
        return nullptr;
    }
    auto global = (jclass) env->NewGlobalRef(local);
    env->DeleteLocalRef(local);
    return global;
}

bool init_refs(JNIEnv * env) {
    g_refs.string_class = global_class(env, "java/lang/String");
    g_refs.result_class = global_class(env, "com/alad/app/offline/NativeResult");
    g_refs.error_class  = global_class(env, "com/alad/app/offline/VoxNexusMtException");
    jclass listener     = env->FindClass("com/alad/app/offline/PartialListener");
    if (!g_refs.string_class || !g_refs.result_class || !g_refs.error_class || !listener) {
        return false;
    }
    g_refs.string_from_bytes = env->GetMethodID(g_refs.string_class, "<init>", "([BLjava/lang/String;)V");
    g_refs.string_get_bytes  = env->GetMethodID(g_refs.string_class, "getBytes", "(Ljava/lang/String;)[B");
    g_refs.result_ctor       = env->GetMethodID(g_refs.result_class, "<init>", "(Ljava/lang/String;IIZZDDDD)V");
    g_refs.error_ctor        = env->GetMethodID(g_refs.error_class, "<init>", "(ILjava/lang/String;)V");
    g_refs.on_partial        = env->GetMethodID(listener, "onPartial", "(Ljava/lang/String;)Z");
    env->DeleteLocalRef(listener);
    jstring utf8 = env->NewStringUTF("UTF-8");
    if (!utf8) {
        return false;
    }
    g_refs.utf8 = (jstring) env->NewGlobalRef(utf8);
    env->DeleteLocalRef(utf8);
    return g_refs.string_from_bytes && g_refs.string_get_bytes && g_refs.result_ctor && g_refs.error_ctor &&
           g_refs.on_partial && g_refs.utf8;
}

std::string to_std(JNIEnv * env, jstring s) {
    if (!s) {
        return {};
    }
    const char * chars = env->GetStringUTFChars(s, nullptr);
    std::string out = chars ? chars : "";
    if (chars) {
        env->ReleaseStringUTFChars(s, chars);
    }
    return out;
}

// NewStringUTF expects modified UTF-8, which differs from real UTF-8 for characters outside the
// BMP (emoji, rare CJK). Going through a byte array and String(byte[], "UTF-8") is always correct.
// Returns nullptr with a pending exception on failure.
jstring from_utf8(JNIEnv * env, const char * s) {
    const jsize n = (jsize) strlen(s);
    jbyteArray bytes = env->NewByteArray(n);
    if (!bytes) {
        return nullptr;
    }
    env->SetByteArrayRegion(bytes, 0, n, reinterpret_cast<const jbyte *>(s));
    auto * out = (jstring) env->NewObject(g_refs.string_class, g_refs.string_from_bytes, bytes, g_refs.utf8);
    env->DeleteLocalRef(bytes);
    return out;
}

// Reads a Java string as real UTF-8 (see from_utf8).
std::string utf8_of(JNIEnv * env, jstring s) {
    auto bytes = (jbyteArray) env->CallObjectMethod(s, g_refs.string_get_bytes, g_refs.utf8);
    if (!bytes) {
        return {};
    }
    const jsize n = env->GetArrayLength(bytes);
    std::string out((size_t) n, '\0');
    env->GetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte *>(out.data()));
    env->DeleteLocalRef(bytes);
    return out;
}

void throw_engine_error(JNIEnv * env, int status, const std::string & message) {
    if (env->ExceptionCheck()) {
        return;
    }
    jstring msg = from_utf8(env, message.c_str());
    if (!msg) {
        return;  // OutOfMemoryError is pending
    }
    auto * ex = (jthrowable) env->NewObject(g_refs.error_class, g_refs.error_ctor, (jint) status, msg);
    env->DeleteLocalRef(msg);
    if (ex) {
        env->Throw(ex);
    }
}

// The last error is thread-local in the library, so it is read right after the failing call.
void throw_last_error(JNIEnv * env, voxnexus_mt_status status) {
    std::string message = voxnexus_mt_status_str(status);
    const char * detail = voxnexus_mt_last_error();
    if (detail && *detail) {
        message += ": ";
        message += detail;
    }
    throw_engine_error(env, (int) status, message);
}

auto * as_ctx(jlong handle) {
    return reinterpret_cast<voxnexus_mt_context *>(handle);
}

struct stream_state {
    JNIEnv    * env;
    jobject     listener;
    std::string last;
};

bool on_progress(const char * text, void * user_data) {
    auto * st = static_cast<stream_state *>(user_data);
    st->last = text;
    if (!st->listener) {
        return true;
    }
    jstring s = from_utf8(st->env, text);
    if (!s) {
        return false;  // the pending exception is rethrown to the caller
    }
    const jboolean keep_going = st->env->CallBooleanMethod(st->listener, g_refs.on_partial, s);
    st->env->DeleteLocalRef(s);
    // returning false, or throwing, stops the translation; an exception is rethrown to the caller
    return keep_going && !st->env->ExceptionCheck();
}

}  // namespace

extern "C" {

JNIEXPORT jint JNI_OnLoad(JavaVM * vm, void * /*reserved*/) {
    JNIEnv * env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK || !init_refs(env)) {
        __android_log_write(ANDROID_LOG_ERROR, TAG, "JNI classes not found (check app/proguard-rules.pro)");
        return JNI_ERR;
    }
    redirect_stderr_to_logcat();
    return JNI_VERSION_1_6;
}

JNIEXPORT jlong JNICALL
Java_com_alad_app_offline_NativeBridge_init(JNIEnv * env, jclass, jstring lib_dir, jstring model_path,
                                                  jint n_threads, jint n_threads_batch) {
    const std::string dir  = to_std(env, lib_dir);
    const std::string path = to_std(env, model_path);
    try {
        std::call_once(g_backends_once, [&] {
            ggml_log_set(ggml_log_to_logcat, nullptr);
            ggml_backend_load_all_from_path(dir.c_str());
            g_cpu_variant = loaded_cpu_variant();
            __android_log_print(ANDROID_LOG_INFO, TAG, "CPU backend: %s", g_cpu_variant.c_str());
        });

        voxnexus_mt_set_log_level(VOXNEXUS_MT_LOG_WARN);

        voxnexus_mt_params params = voxnexus_mt_default_params();
        params.n_threads       = n_threads;
        params.n_threads_batch = n_threads_batch;
        // The default library limits (512 in / 512 out) are designed for batch
        // translation. Live game subtitles are short utterances; 128 input tokens
        // and 96 output tokens reduce KV/context memory and prevent long, rambling
        // generations on mobile while retaining enough room for a full spoken line.
        params.max_input_tokens  = 128;
        params.max_output_tokens = 96;

        voxnexus_mt_context * ctx = nullptr;
        const voxnexus_mt_status status = voxnexus_mt_init(path.c_str(), &params, &ctx);
        if (status != VOXNEXUS_MT_OK) {
            throw_last_error(env, status);
            return 0;
        }
        return reinterpret_cast<jlong>(ctx);
    } catch (const std::exception & e) {
        throw_engine_error(env, VOXNEXUS_MT_ERROR_MODEL_LOAD, std::string("model load failed: ") + e.what());
    } catch (...) {
        throw_engine_error(env, VOXNEXUS_MT_ERROR_MODEL_LOAD, "model load failed");
    }
    return 0;
}

JNIEXPORT void JNICALL
Java_com_alad_app_offline_NativeBridge_free(JNIEnv *, jclass, jlong handle) {
    voxnexus_mt_free(as_ctx(handle));
}

JNIEXPORT jobjectArray JNICALL
Java_com_alad_app_offline_NativeBridge_languages(JNIEnv * env, jclass, jlong handle) {
    const int32_t n = voxnexus_mt_n_languages(as_ctx(handle));
    jobjectArray out = env->NewObjectArray(n, g_refs.string_class, nullptr);
    if (!out) {
        return nullptr;
    }
    for (int32_t i = 0; i < n; i++) {
        jstring code = env->NewStringUTF(voxnexus_mt_language_model_code(as_ctx(handle), i));
        if (!code) {
            return nullptr;
        }
        env->SetObjectArrayElement(out, i, code);
        env->DeleteLocalRef(code);
    }
    return out;
}

JNIEXPORT jobject JNICALL
Java_com_alad_app_offline_NativeBridge_translate(JNIEnv * env, jclass, jlong handle, jstring text,
                                                       jstring source, jstring target, jobject listener) {
    const std::string src_text = utf8_of(env, text);
    const std::string src_lang = to_std(env, source);
    const std::string tgt_lang = to_std(env, target);
    if (env->ExceptionCheck()) {
        return nullptr;
    }

    stream_state st{env, listener, {}};
    voxnexus_mt_result res{};
    voxnexus_mt_status status;
    try {
        status = voxnexus_mt_translate_stream(as_ctx(handle), src_text.c_str(), src_lang.c_str(), tgt_lang.c_str(),
                                              on_progress, &st, &res);
    } catch (const std::exception & e) {
        voxnexus_mt_result_free(&res);
        throw_engine_error(env, VOXNEXUS_MT_ERROR_INFERENCE, std::string("inference failed: ") + e.what());
        return nullptr;
    } catch (...) {
        voxnexus_mt_result_free(&res);
        throw_engine_error(env, VOXNEXUS_MT_ERROR_INFERENCE, "inference failed");
        return nullptr;
    }

    if (env->ExceptionCheck()) {
        voxnexus_mt_result_free(&res);
        return nullptr;  // rethrow the listener's exception
    }
    if (status != VOXNEXUS_MT_OK && status != VOXNEXUS_MT_ERROR_CANCELLED) {
        voxnexus_mt_result_free(&res);
        throw_last_error(env, status);
        return nullptr;
    }

    const bool cancelled = status == VOXNEXUS_MT_ERROR_CANCELLED;
    jstring jtext = from_utf8(env, cancelled ? st.last.c_str() : (res.text ? res.text : ""));
    jobject out = nullptr;
    if (jtext) {
        out = env->NewObject(g_refs.result_class, g_refs.result_ctor, jtext, (jint) res.n_input_tokens,
                             (jint) res.n_output_tokens, (jboolean) res.truncated, (jboolean) cancelled,
                             res.t_encode_ms, res.t_first_token_ms, res.t_decode_ms, res.t_total_ms);
        env->DeleteLocalRef(jtext);
    }
    voxnexus_mt_result_free(&res);
    return out;
}

JNIEXPORT void JNICALL
Java_com_alad_app_offline_NativeBridge_cancel(JNIEnv *, jclass, jlong handle) {
    voxnexus_mt_cancel(as_ctx(handle));
}

JNIEXPORT jstring JNICALL
Java_com_alad_app_offline_NativeBridge_version(JNIEnv * env, jclass) {
    return env->NewStringUTF(voxnexus_mt_version());
}

JNIEXPORT jstring JNICALL
Java_com_alad_app_offline_NativeBridge_cpuVariant(JNIEnv * env, jclass) {
    return env->NewStringUTF(g_cpu_variant.c_str());
}

}  // extern "C"
