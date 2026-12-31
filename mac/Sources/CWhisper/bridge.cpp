// C bridge between Swift and whisper.cpp. Same speech gate as the Android bridge in
// whisper/src/main/cpp/jni.cpp, but running on the GPU and with timestamps on.
#include "bridge.h"

#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "whisper.h"

struct vf_context {
    whisper_context *ctx = nullptr;
    whisper_vad_context *vad = nullptr;
    std::atomic<bool> abort{false};
};

namespace {
constexpr int kSampleRate = 16000;

void logCallback(enum ggml_log_level level, const char *text, void *) {
    if (text != nullptr && level == GGML_LOG_LEVEL_ERROR) fputs(text, stderr);
}
} // namespace

vf_context *vf_init(const char *model_path, const char *vad_path) {
    whisper_log_set(logCallback, nullptr);
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = true;
    cparams.flash_attn = true;
    whisper_context *ctx = whisper_init_from_file_with_params(model_path, cparams);
    if (ctx == nullptr) return nullptr;

    auto *vf = new vf_context();
    vf->ctx = ctx;
    if (vad_path != nullptr) {
        whisper_vad_context_params vparams = whisper_vad_default_context_params();
        vparams.n_threads = 2;
        vparams.use_gpu = false;
        vf->vad = whisper_vad_init_from_file_with_params(vad_path, vparams);
    }
    return vf;
}

void vf_free(vf_context *vf) {
    if (vf == nullptr) return;
    if (vf->vad) whisper_vad_free(vf->vad);
    if (vf->ctx) whisper_free(vf->ctx);
    delete vf;
}

void vf_abort(vf_context *vf) {
    if (vf != nullptr) vf->abort.store(true);
}

char *vf_transcribe(vf_context *vf, const float *samples, size_t count, int threads, const char *prompt) {
    if (vf == nullptr || samples == nullptr) return nullptr;
    vf->abort.store(false);

    // Skip recordings without speech (stops "Thank you." style hallucinations) and trim silence.
    size_t begin = 0;
    size_t end = count;
    if (vf->vad != nullptr && count > 0) {
        whisper_vad_params vp = whisper_vad_default_params();
        vp.threshold = 0.5f;
        vp.min_speech_duration_ms = 200;
        vp.min_silence_duration_ms = 300;
        vp.speech_pad_ms = 250;
        whisper_vad_segments *segs =
            whisper_vad_segments_from_samples(vf->vad, vp, samples, static_cast<int>(count));
        if (segs != nullptr) {
            const int n = whisper_vad_segments_n_segments(segs);
            if (n == 0) {
                whisper_vad_free_segments(segs);
                return strdup("");
            }
            // Segment times are in centiseconds.
            const float t0 = whisper_vad_segments_get_segment_t0(segs, 0);
            const float t1 = whisper_vad_segments_get_segment_t1(segs, n - 1);
            whisper_vad_free_segments(segs);
            const long pad = kSampleRate * 3 / 10;
            const long b = static_cast<long>(t0 * kSampleRate / 100.0f) - pad;
            const long e = static_cast<long>(t1 * kSampleRate / 100.0f) + pad;
            begin = static_cast<size_t>(std::max(0L, b));
            end = static_cast<size_t>(std::min(static_cast<long>(count), std::max(e, b + 1)));
            if (begin >= end) {
                begin = 0;
                end = count;
            }
        }
    }

    std::vector<float> audio(samples + begin, samples + end);
    // Whisper is more reliable with at least a second of input.
    if (audio.size() < static_cast<size_t>(kSampleRate)) audio.resize(kSampleRate, 0.0f);

    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads;
    p.language = "en";
    p.detect_language = false;
    p.translate = false;
    p.no_context = true;
    // Timestamps tell Whisper where it stopped. Without them, when it ends a stretch early (often
    // after a pause), it jumps a full 30 s ahead and drops the words in between. It also cuts long
    // recordings at exact 30 s marks, splitting the word that sits on the mark.
    p.no_timestamps = false;
    p.single_segment = false;
    p.print_special = false;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_timestamps = false;
    p.suppress_blank = true;
    p.suppress_nst = true;
    p.greedy.best_of = 2;
    p.initial_prompt = (prompt != nullptr && prompt[0] != '\0') ? prompt : nullptr;
    // Size the encoder window to the audio (50 frames a second) plus 4 s of margin, not the fixed 30 s.
    // A window shorter than the audio causes repetition loops, hence the margin.
    p.audio_ctx = std::min(1500, std::max(384, static_cast<int>(audio.size() / 320) + 200));
    p.abort_callback = [](void *ud) -> bool { return static_cast<vf_context *>(ud)->abort.load(); };
    p.abort_callback_user_data = vf;

    if (whisper_full(vf->ctx, p, audio.data(), static_cast<int>(audio.size())) != 0) return nullptr;
    if (vf->abort.load()) return nullptr;

    std::string text;
    const int n = whisper_full_n_segments(vf->ctx);
    for (int i = 0; i < n; ++i) {
        const char *t = whisper_full_get_segment_text(vf->ctx, i);
        if (t != nullptr) text += t;
    }
    return strdup(text.c_str());
}
