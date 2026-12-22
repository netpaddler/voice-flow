#pragma once
#include <stdbool.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct vf_context vf_context;

/// Returns NULL if the model can't be loaded. vad_path may be NULL.
vf_context *vf_init(const char *model_path, const char *vad_path);
void vf_free(vf_context *ctx);
/// Safe to call from another thread while vf_transcribe runs.
void vf_abort(vf_context *ctx);
/// 16 kHz mono samples in, malloc'd UTF-8 out (empty when no speech). NULL on failure or abort.
char *vf_transcribe(vf_context *ctx, const float *samples, size_t count, int threads, const char *prompt);

#ifdef __cplusplus
}
#endif
