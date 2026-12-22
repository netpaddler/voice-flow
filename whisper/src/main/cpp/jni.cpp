// JNI bridge between Kotlin (app.voiceflow.whisper.WhisperNative) and whisper.cpp.
// All calls on one context must come from a single thread; WhisperContext.kt guarantees that.
#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <string>
#include <vector>

#include "whisper.h"

#define CS_TAG "VoiceFlowWhisper"

namespace {

constexpr int kSampleRate = 16000;

struct CsContext {
    whisper_context * ctx = nullptr;
    whisper_vad_context * vad = nullptr;
    std::atomic<bool> abort{false};
};

void logCallback(enum ggml_log_level level, const char * text, void *) {
    if (text == nullptr) return;
    int prio;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: prio = ANDROID_LOG_ERROR; break;
        case GGML_LOG_LEVEL_WARN:  prio = ANDROID_LOG_WARN;  break;
        default: return; // info/debug output is per-chunk noise
    }
    __android_log_write(prio, CS_TAG, text);
}

std::string toStdString(JNIEnv * env, jstring s) {
    if (s == nullptr) return {};
    const char * chars = env->GetStringUTFChars(s, nullptr);
    std::string out(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(s, chars);
    return out;
}

jbyteArray toByteArray(JNIEnv * env, const std::string & s) {
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(s.size()));
    if (arr != nullptr && !s.empty()) {
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(s.size()),
                                reinterpret_cast<const jbyte *>(s.data()));
    }
    return arr;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_app_voiceflow_whisper_WhisperNative_initContext(
        JNIEnv * env, jclass, jstring jModelPath, jstring jVadModelPath) {
    whisper_log_set(logCallback, nullptr);

    const std::string modelPath = toStdString(env, jModelPath);
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = true;

    whisper_context * ctx = whisper_init_from_file_with_params(modelPath.c_str(), cparams);
    if (ctx == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, CS_TAG, "failed to load model %s", modelPath.c_str());
        return 0;
    }

    auto * cs = new CsContext();
    cs->ctx = ctx;

    const std::string vadPath = toStdString(env, jVadModelPath);
    if (!vadPath.empty()) {
        whisper_vad_context_params vparams = whisper_vad_default_context_params();
        vparams.n_threads = 2;
        vparams.use_gpu = false;
        cs->vad = whisper_vad_init_from_file_with_params(vadPath.c_str(), vparams);
        if (cs->vad == nullptr) {
            __android_log_print(ANDROID_LOG_WARN, CS_TAG, "VAD model failed to load, continuing without it");
        }
    }
    return static_cast<jlong>(reinterpret_cast<intptr_t>(cs));
}

JNIEXPORT void JNICALL
Java_app_voiceflow_whisper_WhisperNative_freeContext(JNIEnv *, jclass, jlong ptr) {
    auto * cs = reinterpret_cast<CsContext *>(static_cast<intptr_t>(ptr));
    if (cs == nullptr) return;
    if (cs->vad) whisper_vad_free(cs->vad);
    if (cs->ctx) whisper_free(cs->ctx);
    delete cs;
}

JNIEXPORT void JNICALL
Java_app_voiceflow_whisper_WhisperNative_requestAbort(JNIEnv *, jclass, jlong ptr) {
    auto * cs = reinterpret_cast<CsContext *>(static_cast<intptr_t>(ptr));
    if (cs != nullptr) cs->abort.store(true);
}

JNIEXPORT jstring JNICALL
Java_app_voiceflow_whisper_WhisperNative_systemInfo(JNIEnv * env, jclass) {
    return env->NewStringUTF(whisper_print_system_info());
}

// Returns UTF-8 bytes of the transcript (empty when no speech), or null on failure/abort.
JNIEXPORT jbyteArray JNICALL
Java_app_voiceflow_whisper_WhisperNative_transcribe(
        JNIEnv * env, jclass, jlong ptr, jfloatArray jSamples, jint nThreads,
        jbyteArray jPrompt, jboolean fitWindow) {
    auto * cs = reinterpret_cast<CsContext *>(static_cast<intptr_t>(ptr));
    if (cs == nullptr || cs->ctx == nullptr || jSamples == nullptr) return nullptr;
    cs->abort.store(false);

    const jsize total = env->GetArrayLength(jSamples);
    std::vector<float> samples(static_cast<size_t>(total));
    env->GetFloatArrayRegion(jSamples, 0, total, samples.data());

    std::string prompt;
    if (jPrompt != nullptr) {
        const jsize n = env->GetArrayLength(jPrompt);
        prompt.resize(static_cast<size_t>(n));
        env->GetByteArrayRegion(jPrompt, 0, n, reinterpret_cast<jbyte *>(&prompt[0]));
    }

    // 1) Voice activity gate: skip chunks without speech (stops "Thank you." style hallucinations)
    //    and trim silence around the speech so the model sees less padding.
    size_t begin = 0;
    size_t end = samples.size();
    if (cs->vad != nullptr && !samples.empty()) {
        whisper_vad_params vp = whisper_vad_default_params();
        vp.threshold = 0.5f;
        vp.min_speech_duration_ms = 200;
        vp.min_silence_duration_ms = 300;
        vp.speech_pad_ms = 250;
        whisper_vad_segments * segs = whisper_vad_segments_from_samples(
                cs->vad, vp, samples.data(), static_cast<int>(samples.size()));
        if (segs != nullptr) {
            const int n = whisper_vad_segments_n_segments(segs);
            if (n == 0) {
                whisper_vad_free_segments(segs);
                return toByteArray(env, std::string());
            }
            // segment times are in centiseconds
            const float t0 = whisper_vad_segments_get_segment_t0(segs, 0);
            const float t1 = whisper_vad_segments_get_segment_t1(segs, n - 1);
            whisper_vad_free_segments(segs);
            const long pad = kSampleRate * 3 / 10; // 300 ms
            long b = static_cast<long>(t0 * kSampleRate / 100.0f) - pad;
            long e = static_cast<long>(t1 * kSampleRate / 100.0f) + pad;
            begin = static_cast<size_t>(std::max(0L, b));
            end = static_cast<size_t>(std::min(static_cast<long>(samples.size()), std::max(e, b + 1)));
            if (begin >= end) {
                begin = 0;
                end = samples.size();
            }
        }
    }

    std::vector<float> audio(samples.begin() + static_cast<long>(begin), samples.begin() + static_cast<long>(end));
    // Whisper is more reliable with at least ~1 s of input; pad short utterances ("Yes.") with silence.
    if (audio.size() < static_cast<size_t>(kSampleRate)) {
        audio.resize(static_cast<size_t>(kSampleRate), 0.0f);
    }

    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = nThreads > 0 ? nThreads : 4;
    p.language = "en";
    p.detect_language = false;
    p.translate = false;
    p.no_context = true;
    p.no_timestamps = true;
    p.single_segment = false;
    p.print_special = false;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_timestamps = false;
    p.suppress_blank = true;
    p.suppress_nst = true;
    p.greedy.best_of = 2;
    p.initial_prompt = prompt.empty() ? nullptr : prompt.c_str();
    if (fitWindow) {
        // Size the encoder window to the audio (50 frames per second) plus 4 s of margin instead of
        // the fixed 30 s. A window shorter than the audio causes repetition loops, hence the margin.
        const int frames = static_cast<int>(audio.size() / 320) + 200;
        p.audio_ctx = std::min(1500, std::max(384, frames));
    }
    p.abort_callback = [](void * ud) -> bool {
        return static_cast<CsContext *>(ud)->abort.load();
    };
    p.abort_callback_user_data = cs;

    const int rc = whisper_full(cs->ctx, p, audio.data(), static_cast<int>(audio.size()));
    if (rc != 0) {
        if (!cs->abort.load()) {
            __android_log_print(ANDROID_LOG_WARN, CS_TAG, "whisper_full failed: %d", rc);
        }
        return nullptr;
    }

    std::string text;
    const int nSegments = whisper_full_n_segments(cs->ctx);
    for (int i = 0; i < nSegments; ++i) {
        const char * t = whisper_full_get_segment_text(cs->ctx, i);
        if (t != nullptr) text += t;
    }
    return toByteArray(env, text);
}

} // extern "C"
