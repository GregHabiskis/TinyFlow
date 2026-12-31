// SPDX-License-Identifier: GPL-3.0-or-later
#include <stddef.h>
#include <stdint.h>

static int sample(const uint8_t *pcm)
{
    // parec supplies little-endian bytes, with no alignment guarantee.
    return (int)pcm[0] + 256 * (int)(pcm[1] ^ 128) - 32768;
}

uint64_t tinyflow_pcm_stats(const uint8_t *pcm, size_t count, int *peak)
{
    uint64_t power = 0;
    int maximum = 0;
    for (size_t i = 0; i < count; ++i, pcm += 2) {
        int value = sample(pcm);
        int magnitude = value < 0 ? -value : value;
        if (magnitude > maximum)
            maximum = magnitude;
        power += (uint64_t)(value * value);
    }
    *peak = maximum;
    return power;
}

void tinyflow_pcm_float(const uint8_t *pcm, size_t count, float *output)
{
    for (size_t i = 0; i < count; ++i, pcm += 2)
        output[i] = sample(pcm) * (1.0f / 32768.0f);
}
