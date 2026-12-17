#include <android/log.h>
#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "whisper.h"

#define LOG_TAG "NeuroEdgeWhisperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr jbyte STATUS_OK = 0;
constexpr jbyte STATUS_CANCELLED = 1;
constexpr jbyte STATUS_BUSY = 2;
constexpr jbyte STATUS_ERROR = 3;

struct WhisperHandle {
    whisper_context* ctx = nullptr;
    std::atomic<bool> cancel_requested{false};
    std::mutex mutex;
};

jbyteArray makeMetaStatusResult(
    JNIEnv* env,
    jbyte status,
    const std::string& lang,
    const std::string& payload
) {
    const jbyte lang_len = static_cast<jbyte>(std::min<size_t>(lang.size(), 63));
    const jsize payload_len = static_cast<jsize>(payload.size());
    jbyteArray out = env->NewByteArray(2 + lang_len + payload_len);
    if (out == nullptr) {
        return nullptr;
    }
    env->SetByteArrayRegion(out, 0, 1, &status);
    env->SetByteArrayRegion(out, 1, 1, &lang_len);
    if (lang_len > 0) {
        env->SetByteArrayRegion(
            out,
            2,
            lang_len,
            reinterpret_cast<const jbyte*>(lang.data())
        );
    }
    if (payload_len > 0) {
        env->SetByteArrayRegion(
            out,
            2 + lang_len,
            payload_len,
            reinterpret_cast<const jbyte*>(payload.data())
        );
    }
    return out;
}

jbyteArray makeStatusResult(JNIEnv* env, jbyte status, const std::string& payload) {
    const jsize payload_len = static_cast<jsize>(payload.size());
    jbyteArray out = env->NewByteArray(1 + payload_len);
    if (out == nullptr) {
        return nullptr;
    }
    env->SetByteArrayRegion(out, 0, 1, &status);
    if (payload_len > 0) {
        env->SetByteArrayRegion(
            out,
            1,
            payload_len,
            reinterpret_cast<const jbyte*>(payload.data())
        );
    }
    return out;
}

bool abortCallback(void* user_data) {
    auto* handle = static_cast<WhisperHandle*>(user_data);
    return handle != nullptr && handle->cancel_requested.load(std::memory_order_acquire);
}

bool encoderBeginCallback(whisper_context*, whisper_state*, void* user_data) {
    auto* handle = static_cast<WhisperHandle*>(user_data);
    return handle == nullptr || !handle->cancel_requested.load(std::memory_order_acquire);
}

void whisperAndroidLogCallback(ggml_log_level level, const char* text, void*) {
    if (text == nullptr) {
        return;
    }
    int prio = ANDROID_LOG_INFO;
    if (level == GGML_LOG_LEVEL_ERROR) {
        prio = ANDROID_LOG_ERROR;
    } else if (level == GGML_LOG_LEVEL_WARN) {
        prio = ANDROID_LOG_WARN;
    } else if (level == GGML_LOG_LEVEL_DEBUG) {
        prio = ANDROID_LOG_DEBUG;
    }
    __android_log_print(prio, LOG_TAG, "%s", text);
}

jbyteArray transcribeInternal(
    JNIEnv* env,
    jlong handle_ptr,
    jfloatArray pcm_samples,
    jstring language_code,
    jint num_threads,
    bool include_lang_meta
) {
    auto respondError = [&](jbyte status, const std::string& msg) {
        return include_lang_meta
            ? makeMetaStatusResult(env, status, "", msg)
            : makeStatusResult(env, status, msg);
    };

    if (handle_ptr == 0L) {
        return respondError(STATUS_ERROR, "Whisper context handle is null");
    }
    if (pcm_samples == nullptr) {
        return respondError(STATUS_ERROR, "PCM sample array is null");
    }

    auto* handle = reinterpret_cast<WhisperHandle*>(handle_ptr);
    std::unique_lock<std::mutex> lock(handle->mutex, std::try_to_lock);
    if (!lock.owns_lock()) {
        return respondError(STATUS_BUSY, "Another Whisper transcription is already running");
    }

    if (handle->ctx == nullptr) {
        return respondError(STATUS_ERROR, "Whisper context has been released");
    }

    handle->cancel_requested.store(false, std::memory_order_release);

    std::string lang = "auto";
    if (language_code != nullptr) {
        const char* lang_cstr = env->GetStringUTFChars(language_code, nullptr);
        if (lang_cstr != nullptr) {
            lang.assign(lang_cstr);
            env->ReleaseStringUTFChars(language_code, lang_cstr);
        }
    }

    const bool is_auto = (lang.empty() || lang == "auto" || lang == "unknown");
    const jsize n_samples = env->GetArrayLength(pcm_samples);
    if (n_samples <= 0) {
        return respondError(STATUS_ERROR, "Audio buffer is empty");
    }

    std::vector<float> audio(static_cast<size_t>(n_samples));
    env->GetFloatArrayRegion(pcm_samples, 0, n_samples, audio.data());

    const int is_multilingual = whisper_is_multilingual(handle->ctx);
    const int n_vocab = whisper_n_vocab(handle->ctx);
    int requested_lang_id = -1;
    if (!is_auto) {
        requested_lang_id = whisper_lang_id(lang.c_str());
        if (requested_lang_id < 0) {
            return respondError(
                STATUS_ERROR,
                "Unsupported Whisper language code: " + lang
            );
        }
    }
    if (!is_multilingual && (is_auto || lang != "en")) {
        return respondError(
            STATUS_ERROR,
            "Loaded Whisper model is English-only (n_vocab=" + std::to_string(n_vocab) + "), cannot transcribe " + lang
        );
    }

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = num_threads > 0 ? static_cast<int>(num_threads) : 4;
    params.translate = false;  // Transcription mode only; preserve original language script.
    params.detect_language = false;  // Auto-detect + decode when params.language == "auto".
    params.language = is_auto ? "auto" : lang.c_str();
    params.initial_prompt = nullptr;
    params.carry_initial_prompt = false;
    params.prompt_tokens = nullptr;
    params.prompt_n_tokens = 0;
    params.no_context = true;
    params.no_timestamps = true;
    params.single_segment = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_special = false;
    params.print_timestamps = false;
    params.abort_callback = abortCallback;
    params.abort_callback_user_data = handle;
    params.encoder_begin_callback = encoderBeginCallback;
    params.encoder_begin_callback_user_data = handle;

    LOGI(
        "whisper_full start: multilingual=%d n_vocab=%d req_lang=%s req_lang_id=%d auto=%d translate=%d detect_only=%d no_context=%d samples=%d threads=%d",
        is_multilingual,
        n_vocab,
        params.language,
        requested_lang_id,
        is_auto ? 1 : 0,
        params.translate ? 1 : 0,
        params.detect_language ? 1 : 0,
        params.no_context ? 1 : 0,
        static_cast<int>(n_samples),
        params.n_threads
    );

    whisper_reset_timings(handle->ctx);

    const int rc = whisper_full(
        handle->ctx,
        params,
        audio.data(),
        static_cast<int>(n_samples)
    );

    if (handle->cancel_requested.load(std::memory_order_acquire)) {
        return respondError(STATUS_CANCELLED, "Whisper transcription cancelled");
    }

    if (rc != 0) {
        return respondError(
            STATUS_ERROR,
            "whisper_full failed with exit code " + std::to_string(rc)
        );
    }

    const int effective_lang_id = whisper_full_lang_id(handle->ctx);
    const char* effective_lang_str = whisper_lang_str(effective_lang_id);
    const std::string detected_lang = effective_lang_str != nullptr
        ? std::string(effective_lang_str)
        : (is_auto ? "" : lang);

    std::string transcript;
    const int n_segments = whisper_full_n_segments(handle->ctx);
    for (int i = 0; i < n_segments; ++i) {
        const char* seg_text = whisper_full_get_segment_text(handle->ctx, i);
        if (seg_text != nullptr) {
            transcript.append(seg_text);
        }
    }

    LOGI(
        "whisper_full done: req_lang=%s eff_lang=%s(%d) segments=%d out_bytes=%zu",
        params.language,
        detected_lang.c_str(),
        effective_lang_id,
        n_segments,
        transcript.size()
    );

    return include_lang_meta
        ? makeMetaStatusResult(env, STATUS_OK, detected_lang, transcript)
        : makeStatusResult(env, STATUS_OK, transcript);
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_example_blindassistcompanion_data_speech_WhisperNativeBridge_nativeInitFromFile(
    JNIEnv* env,
    jobject,
    jstring model_path
) {
    if (model_path == nullptr) {
        LOGE("nativeInitFromFile called with null model_path");
        return 0L;
    }

    whisper_log_set(whisperAndroidLogCallback, nullptr);

    const char* path_cstr = env->GetStringUTFChars(model_path, nullptr);
    if (path_cstr == nullptr) {
        return 0L;
    }
    const std::string path_str(path_cstr);
    env->ReleaseStringUTFChars(model_path, path_cstr);

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = false;

    whisper_context* ctx = whisper_init_from_file_with_params(path_str.c_str(), cparams);
    if (ctx == nullptr) {
        LOGE("whisper_init_from_file_with_params failed for %s", path_str.c_str());
        return 0L;
    }

    auto* handle = new WhisperHandle();
    handle->ctx = ctx;
    LOGI("Initialized whisper context from %s", path_str.c_str());
    return reinterpret_cast<jlong>(handle);
}

JNIEXPORT void JNICALL
Java_com_example_blindassistcompanion_data_speech_WhisperNativeBridge_nativeCancel(
    JNIEnv*,
    jobject,
    jlong handle_ptr
) {
    if (handle_ptr == 0L) {
        return;
    }
    auto* handle = reinterpret_cast<WhisperHandle*>(handle_ptr);
    handle->cancel_requested.store(true, std::memory_order_release);
}

JNIEXPORT void JNICALL
Java_com_example_blindassistcompanion_data_speech_WhisperNativeBridge_nativeFree(
    JNIEnv*,
    jobject,
    jlong handle_ptr
) {
    if (handle_ptr == 0L) {
        return;
    }
    auto* handle = reinterpret_cast<WhisperHandle*>(handle_ptr);
    handle->cancel_requested.store(true, std::memory_order_release);
    {
        std::lock_guard<std::mutex> lock(handle->mutex);
        if (handle->ctx != nullptr) {
            whisper_free(handle->ctx);
            handle->ctx = nullptr;
        }
    }
    delete handle;
    LOGI("Released whisper context");
}

JNIEXPORT jbyteArray JNICALL
Java_com_example_blindassistcompanion_data_speech_WhisperNativeBridge_nativeTranscribePcm(
    JNIEnv* env,
    jobject,
    jlong handle_ptr,
    jfloatArray pcm_samples,
    jstring language_code,
    jint num_threads
) {
    return transcribeInternal(env, handle_ptr, pcm_samples, language_code, num_threads, false);
}

JNIEXPORT jbyteArray JNICALL
Java_com_example_blindassistcompanion_data_speech_WhisperNativeBridge_nativeTranscribePcmWithMeta(
    JNIEnv* env,
    jobject,
    jlong handle_ptr,
    jfloatArray pcm_samples,
    jstring language_code,
    jint num_threads
) {
    return transcribeInternal(env, handle_ptr, pcm_samples, language_code, num_threads, true);
}

JNIEXPORT jbyteArray JNICALL
Java_com_example_blindassistcompanion_data_speech_WhisperNativeBridge_nativeGetSystemInfo(
    JNIEnv* env,
    jobject
) {
    const char* info = whisper_print_system_info();
    const std::string text = info != nullptr ? info : "";
    const jsize len = static_cast<jsize>(text.size());
    jbyteArray out = env->NewByteArray(len);
    if (out != nullptr && len > 0) {
        env->SetByteArrayRegion(out, 0, len, reinterpret_cast<const jbyte*>(text.data()));
    }
    return out;
}

}  // extern "C"
