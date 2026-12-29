/* Whole-clip Android CPU comparator. Same order file and six output columns
 * as scripts/speech/hex-compare/android/hearthbench.cpp. */
#define _POSIX_C_SOURCE 200809L
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <time.h>
#include "tstt.h"

static double millis(clockid_t clock) {
    struct timespec t;
    if (clock_gettime(clock, &t)) {
        perror("clock_gettime");
        exit(1);
    }
    return t.tv_sec * 1000.0 + t.tv_nsec / 1e6;
}

/* Do not let a damaged recording silently enter the comparison. */
static int read_clip(const char *id, float **out) {
    char path[256];
    if (!*id || strlen(id) > 240 || strpbrk(id, "/\\")) return -1;
    snprintf(path, sizeof(path), "wavs/%s.wav", id);
    FILE *file = fopen(path, "rb");
    if (!file) return -1;
    uint8_t h[44];
    uint32_t size, riff;
    int result = -1;
    if (fread(h, 1, sizeof(h), file) != sizeof(h) || memcmp(h, "RIFF", 4) ||
        memcmp(h + 8, "WAVEfmt \x10\0\0\0\1\0\1\0\x80\x3e\0\0\0\x7d\0\0\2\0\x10\0data", 32)) goto done;
    memcpy(&size, h + 40, sizeof(size));
    memcpy(&riff, h + 4, sizeof(riff));
    if (!size || size % 2 || size > 60 * 16000 * 2 || riff != size + 36) goto done;
    *out = malloc(size / 2 * sizeof(float));
    if (!*out) goto done;
    for (uint32_t at = 0; at < size / 2;) {
        int16_t pcm[4096];
        uint32_t count = size / 2 - at;
        if (count > 4096) count = 4096;
        if (fread(pcm, sizeof(pcm[0]), count, file) != count) goto done;
        for (uint32_t i = 0; i < count; ++i) (*out)[at++] = pcm[i] / 32768.0f;
    }
    if (fgetc(file) == EOF && !ferror(file)) result = (int)(size / 2);
done:
    fclose(file);
    return result;
}

static int measure(tstt_model *model, const char *id, double load_ms) {
    static char text[65536];
    float *samples = NULL;
    int n = read_clip(id, &samples);
    if (n < 0) {
        free(samples);
        fprintf(stderr, "Expected 16 kHz mono PCM16 WAV up to 60s: %s\n", id);
        return 1;
    }
    double wall = millis(CLOCK_MONOTONIC), cpu = millis(CLOCK_PROCESS_CPUTIME_ID);
    int bytes = tstt_transcribe(model, samples, n, text, sizeof(text));
    wall = millis(CLOCK_MONOTONIC) - wall;
    cpu = millis(CLOCK_PROCESS_CPUTIME_ID) - cpu;
    free(samples);
    if (bytes < 0 || (size_t)bytes >= sizeof(text) - 1) {
        fprintf(stderr, "Failed or truncated transcription: %s\n", id);
        return 1;
    }
    for (int i = 0; i < bytes; i++)
        if (text[i] == '\t' || text[i] == '\r' || text[i] == '\n') text[i] = ' ';
    struct rusage usage;
    if (getrusage(RUSAGE_SELF, &usage)) {
        perror("getrusage");
        return 1;
    }
    return printf("%s\t%.3f\t%.3f\t%.3f\t%ld\t%s\n", id, wall, cpu, load_ms,
                  usage.ru_maxrss, text) < 0 || fflush(stdout);
}

static int run(FILE *order, tstt_model *model, double load_ms) {
    char row[300], language[32] = "";
    while (fgets(row, sizeof(row), order)) {
        row[strcspn(row, "\r\n")] = 0;
        char *lang = strchr(row, '\t');
        if (!lang || !*++lang || strlen(lang) >= sizeof(language) || strchr(lang, '\t') ||
            (*language && strcmp(language, lang))) {
            fprintf(stderr, "Expected clip ID, tab and one language per process\n");
            return 1;
        }
        lang[-1] = 0;
        if (!*language) {
            strcpy(language, lang);
            if (tstt_set_language(model, language)) {
                fprintf(stderr, "Unsupported language: %s\n", language);
                return 1;
            }
        }
        if (measure(model, row, load_ms)) return 1;
    }
    return !*language || ferror(order);
}

int main(int argc, char **argv) {
    char *end;
    long threads;
    if (argc != 4 || (threads = strtol(argv[2], &end, 10)) < 1 || threads > 32 || *end) {
        fprintf(stderr, "usage: tsttbench MODEL.tstt THREADS order.tsv\n");
        return 2;
    }
    FILE *order = fopen(argv[3], "r");
    if (!order) {
        perror(argv[3]);
        return 1;
    }
    double start = millis(CLOCK_MONOTONIC);
    tstt_model *model = tstt_load(argv[1]);
    int status = 1;
    if (model && tstt_set_threads(model, (int)threads) == threads) {
        double load_ms = millis(CLOCK_MONOTONIC) - start;
        fprintf(stderr, "tstt %s %s threads=%d whole-clip\n", TSTT_REV,
                tstt_info(model), tstt_get_threads(model));
        status = run(order, model, load_ms);
    } else {
        fprintf(stderr, "Failed to open model with %ld threads\n", threads);
    }
    if (model) tstt_free(model);
    fclose(order);
    return status;
}
