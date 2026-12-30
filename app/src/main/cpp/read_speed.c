#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdlib.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#include "native.h"

#define MAX_THREADS 16

typedef struct {
    const char *path;
    int64_t places; /* how many blocks the file holds */
    size_t block;
    int reads;
    unsigned seed;
    int rc;
} reader;

static void *read_blocks(void *opaque) {
    reader *r = opaque;
    int fd = open(r->path, O_RDONLY | O_DIRECT | O_CLOEXEC);
    if (fd < 0) { r->rc = -errno; return NULL; }
    void *buf = NULL;
    if (posix_memalign(&buf, 16384, r->block) != 0) { r->rc = -ENOMEM; close(fd); return NULL; }
    for (int i = 0; i < r->reads && r->rc == 0; i++) {
        int64_t at = (int64_t)(rand_r(&r->seed) % r->places) * (int64_t)r->block;
        ssize_t n = pread(fd, buf, r->block, at);
        if (n != (ssize_t)r->block) r->rc = n < 0 ? -errno : -EIO;
    }
    free(buf);
    close(fd);
    return NULL;
}

int64_t read_speed(const char *path, int threads, size_t block, int64_t total) {
    struct stat st;
    if (stat(path, &st) != 0) return -errno;
    if (threads < 1 || threads > MAX_THREADS || block == 0 || block % 4096 || st.st_size < (int64_t)block) return -EINVAL;
    pthread_t ids[MAX_THREADS];
    reader r[MAX_THREADS];
    struct timespec a, b;
    int started = 0, rc = 0;
    int reads = (int)(total / threads / (int64_t)block);
    if (reads < 1) reads = 1;
    clock_gettime(CLOCK_MONOTONIC, &a);
    for (; started < threads; started++) {
        r[started] = (reader){path, st.st_size / (int64_t)block, block, reads, (unsigned)started * 7919u + 1u, 0};
        rc = -pthread_create(&ids[started], NULL, read_blocks, &r[started]);
        if (rc != 0) break;
    }
    for (int i = 0; i < started; i++) {
        pthread_join(ids[i], NULL);
        if (rc == 0) rc = r[i].rc;
    }
    clock_gettime(CLOCK_MONOTONIC, &b);
    if (rc != 0) return rc;
    double s = (double)(b.tv_sec - a.tv_sec) + (double)(b.tv_nsec - a.tv_nsec) / 1e9;
    return (int64_t)((double)threads * reads * (double)block / 1e6 / (s > 1e-6 ? s : 1e-6));
}
