#include <errno.h>
#include <fcntl.h>
#include <linux/falloc.h>
#include <unistd.h>

#include "native.h"

int punch_hole(const char *path, const int64_t *off, const int64_t *len, int n) {
    int fd = open(path, O_RDWR | O_CLOEXEC);
    if (fd < 0) return -errno;
    int rc = 0;
    for (int i = 0; i < n && rc == 0; i++) {
        int r;
        do {
            r = fallocate64(fd, FALLOC_FL_PUNCH_HOLE | FALLOC_FL_KEEP_SIZE, off[i], len[i]);
        } while (r != 0 && errno == EINTR);
        if (r != 0) rc = -errno;
    }
    if (fsync(fd) != 0 && rc == 0) rc = -errno;
    close(fd);
    return rc;
}
