#include <stddef.h>

// UTF-8 JSON arrays, one per line. Empty for no speech, NULL for an error.
// The caller frees the result.
char *frame_recognize(const char *model, const char *vad, const char *lid,
                        const float *pcm, size_t count);
