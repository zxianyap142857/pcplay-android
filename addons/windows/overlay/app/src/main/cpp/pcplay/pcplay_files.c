/*
 * PCPlay Windows add-on: lets Wine read big game files in place.
 *
 * The add-on prepares each game in its own storage. Big read-only files
 * (archives, movies, music) are empty placeholders of the right size there,
 * so the game is not stored twice. This library is preloaded into the Wine
 * processes (LD_PRELOAD). When a process opens one of those placeholders for
 * reading, the library asks the add-on (over a private local socket) for the
 * real file and puts it in place of the placeholder, under the same file
 * descriptor number. Everything else is left alone.
 *
 * The library never decodes or changes game data; it only hands over the
 * file the game asked for, read-only.
 *
 * Environment (set by the add-on):
 *   PCPLAY_FILES_MAP     text file, one line per placeholder: "<dev> <ino> <index>"
 *   PCPLAY_FILES_SOCKET  abstract socket name of the add-on's file broker
 *   PCPLAY_FILES_LOG     test builds only: "1" writes what the library does
 *                        to stderr, which ends up in the add-on's Wine log
 *   PCPLAY_GAME_DIR      test builds only: opens under this folder are logged
 *
 * The same source is built twice:
 *  - for arm64 (Android), preloaded into Box64 itself (LD_PRELOAD), and
 *  - for x86_64 Linux, preloaded into the emulated Wine (BOX64_LD_PRELOAD).
 *    Box64 calls some C library functions straight from the system library,
 *    past LD_PRELOAD, so Wine's opens are caught on the emulated side.
 * When both catch an open, the first one swaps the file; the second sees the
 * real file and leaves it alone.
 *
 * Part of the PCPlay Windows add-on overlay.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdarg.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h> /* snprintf only */
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/un.h>
#include <unistd.h>

#if defined(__x86_64__)
/*
 * Box64's C library for Android has no __errno_location, which glibc code
 * uses for errno, and a call to a missing function stops the process. So
 * the x86_64 build looks errno up at start and works without it if absent.
 */
static int *(*errno_fn)(void);
static int no_errno;
static int *errno_ptr(void) {
    return errno_fn != NULL ? errno_fn() : &no_errno;
}
#undef errno
#define errno (*errno_ptr())
#endif

#define MAX_LINKS 20000
#define MAX_SOCKET_NAME 100

struct link {
    uint64_t dev;
    uint64_t ino;
    uint32_t index;
};

static struct link *links;
static size_t link_count;
static char socket_name[MAX_SOCKET_NAME + 1];
static pthread_once_t load_once = PTHREAD_ONCE_INIT;
static int log_on;
static int unlisted_logged;
static char game_dir[512];
static size_t game_dir_len;
static int game_opens_logged;
#define MAX_GAME_OPEN_LOGS 60
#define MAX_UNLISTED_LOGS 20
#define MAX_PATH_LOG 200

/* Test builds only. One line per call, so lines from several processes do not mix. */
__attribute__((format(printf, 1, 2)))
static void say(const char *format, ...) {
    if (!log_on) return;
    char line[512];
#if defined(__x86_64__)
    int n = snprintf(line, sizeof(line), "pcplay-files-x64[%d]: ", (int) getpid());
#else
    int n = snprintf(line, sizeof(line), "pcplay-files[%d]: ", (int) getpid());
#endif
    va_list ap;
    va_start(ap, format);
    if (n > 0 && (size_t) n < sizeof(line)) n += vsnprintf(line + n, sizeof(line) - (size_t) n, format, ap);
    va_end(ap);
    if (n <= 0) return;
    if ((size_t) n >= sizeof(line) - 1) n = (int) sizeof(line) - 2;
    line[n++] = '\n';
    ssize_t ignored = write(2, line, (size_t) n);
    (void) ignored;
}

static const char *short_path(const char *path) {
    if (path == NULL) return "(fd)";
    size_t len = strlen(path);
    return len > MAX_PATH_LOG ? path + len - MAX_PATH_LOG : path;
}

typedef int (*open_fn)(const char *, int, ...);
typedef int (*openat_fn)(int, const char *, int, ...);
typedef int (*open2_fn)(const char *, int);
typedef int (*openat2_fn)(int, const char *, int);

static open_fn real_open;
static open_fn real_open64;
static openat_fn real_openat;
static openat_fn real_openat64;
static open2_fn real___open_2;
static openat2_fn real___openat_2;
static open2_fn real___open64_2;
static openat2_fn real___openat64_2;

static int compare_links(const void *a, const void *b) {
    const struct link *x = a, *y = b;
    if (x->dev != y->dev) return x->dev < y->dev ? -1 : 1;
    if (x->ino != y->ino) return x->ino < y->ino ? -1 : 1;
    return 0;
}

static void load(void) {
#if defined(__x86_64__)
    errno_fn = (int *(*)(void)) dlsym(RTLD_DEFAULT, "__errno_location");
    if (errno_fn == NULL) errno_fn = (int *(*)(void)) dlsym(RTLD_DEFAULT, "__errno");
#endif
    real_open = (open_fn) dlsym(RTLD_NEXT, "open");
    real_open64 = (open_fn) dlsym(RTLD_NEXT, "open64");
    real_openat = (openat_fn) dlsym(RTLD_NEXT, "openat");
    real_openat64 = (openat_fn) dlsym(RTLD_NEXT, "openat64");
    real___open_2 = (open2_fn) dlsym(RTLD_NEXT, "__open_2");
    real___openat_2 = (openat2_fn) dlsym(RTLD_NEXT, "__openat_2");
    real___open64_2 = (open2_fn) dlsym(RTLD_NEXT, "__open64_2");
    real___openat64_2 = (openat2_fn) dlsym(RTLD_NEXT, "__openat64_2");

    const char *logging = getenv("PCPLAY_FILES_LOG");
    log_on = logging != NULL && strcmp(logging, "1") == 0;
    const char *dir = getenv("PCPLAY_GAME_DIR");
    if (log_on && dir != NULL && strlen(dir) > 1 && strlen(dir) < sizeof(game_dir)) {
        strcpy(game_dir, dir);
        game_dir_len = strlen(dir);
    }

    const char *name = getenv("PCPLAY_FILES_SOCKET");
    const char *map = getenv("PCPLAY_FILES_MAP");
    if (name == NULL || map == NULL || strlen(name) == 0 || strlen(name) > MAX_SOCKET_NAME) {
        say("no file list given, not active");
        return;
    }
    if (real_openat == NULL) {
        say("openat not found, not active");
        return;
    }

    int fd = real_openat(AT_FDCWD, map, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        say("cannot read the file list (errno %d), not active", errno);
        return;
    }
    /* Parsed by hand: no stdio, so the x86_64 build needs only basic C library calls. */
    struct link *table = calloc(MAX_LINKS, sizeof(struct link));
    size_t count = 0;
    if (table != NULL) {
        char buf[4096];
        uint64_t numbers[3] = {0, 0, 0};
        int field = 0, in_number = 0;
        ssize_t got;
        while (count < MAX_LINKS && (got = read(fd, buf, sizeof(buf))) > 0) {
            for (ssize_t i = 0; i < got && count < MAX_LINKS; i++) {
                char c = buf[i];
                if (c >= '0' && c <= '9') {
                    numbers[field] = numbers[field] * 10 + (uint64_t) (c - '0');
                    in_number = 1;
                    continue;
                }
                if (in_number) {
                    in_number = 0;
                    field++;
                }
                if (c == '\n') {
                    if (field == 3) {
                        table[count].dev = numbers[0];
                        table[count].ino = numbers[1];
                        table[count].index = (uint32_t) numbers[2];
                        count++;
                    }
                    field = 0;
                    numbers[0] = numbers[1] = numbers[2] = 0;
                } else if (field > 2) {
                    field = 3; /* extra text on the line: ignored */
                }
            }
        }
    }
    close(fd);
    if (count == 0) {
        free(table);
        say("file list is empty, not active");
        return;
    }
    qsort(table, count, sizeof(struct link), compare_links);
    strcpy(socket_name, name);
    links = table;
    link_count = count;
    say("active, %zu files", count);
}

/* Runs when the library is loaded, so the log shows every process it is in. */
__attribute__((constructor)) static void on_load(void) {
    pthread_once(&load_once, load);
}

static const struct link *find(const struct stat *st) {
    struct link key = {(uint64_t) st->st_dev, (uint64_t) st->st_ino, 0};
    return bsearch(&key, links, link_count, sizeof(struct link), compare_links);
}

/* Asks the add-on for the real file behind placeholder number [index]. */
static int fetch(uint32_t index) {
    int s = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (s < 0) return -1;
    struct sockaddr_un addr;
    memset(&addr, 0, sizeof(addr));
    addr.sun_family = AF_UNIX;
    size_t len = strlen(socket_name);
    /* Abstract namespace: leading NUL byte, no file on disk. */
    memcpy(addr.sun_path + 1, socket_name, len);
    socklen_t addr_len = (socklen_t) (offsetof(struct sockaddr_un, sun_path) + 1 + len);
    if (connect(s, (struct sockaddr *) &addr, addr_len) != 0) {
        close(s);
        return -1;
    }
    char request[32];
    int n = snprintf(request, sizeof(request), "%u\n", index);
    if (write(s, request, (size_t) n) != n) {
        close(s);
        return -1;
    }
    char reply = 0;
    struct iovec iov = {&reply, 1};
    char control[CMSG_SPACE(sizeof(int))];
    memset(control, 0, sizeof(control));
    struct msghdr msg;
    memset(&msg, 0, sizeof(msg));
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;
    msg.msg_control = control;
    msg.msg_controllen = sizeof(control);
    ssize_t got;
    do {
        got = recvmsg(s, &msg, MSG_CMSG_CLOEXEC);
    } while (got < 0 && errno == EINTR);
    close(s);
    if (got != 1 || reply != 'K') return -1;
    for (struct cmsghdr *c = CMSG_FIRSTHDR(&msg); c != NULL; c = CMSG_NXTHDR(&msg, c)) {
        if (c->cmsg_level == SOL_SOCKET && c->cmsg_type == SCM_RIGHTS) {
            int fd;
            memcpy(&fd, CMSG_DATA(c), sizeof(int));
            return fd;
        }
    }
    return -1;
}

/*
 * After an open: if [fd] is a placeholder, swap in the real file (read-only).
 * A placeholder opened for writing still gets the real file, so reads work;
 * writes fail, which is better than the game reading an empty placeholder.
 * An open that creates or empties the file is left alone.
 */
static int swap_in(int fd, int flags, const char *path) {
    if (log_on && path != NULL && game_opens_logged < MAX_GAME_OPEN_LOGS) {
        /* Wine opens drive D: files through its dosdevices link. */
        const char *rest = NULL;
        const char *link = strstr(path, "/dosdevices/d:/");
        if (link != NULL) rest = link + strlen("/dosdevices/d:");
        else if (game_dir_len > 0 && strncmp(path, game_dir, game_dir_len) == 0 && path[game_dir_len] == '/') rest = path + game_dir_len;
        if (rest != NULL) {
            int saved_errno = errno;
            game_opens_logged++;
            if (fd < 0) say("game opens %s: failed (errno %d)", rest, saved_errno);
            else say("game opens %s (flags 0x%x)", rest, (unsigned) flags);
            errno = saved_errno;
        }
    }
    if (fd < 0 || (flags & O_DIRECTORY)) return fd;
    struct stat st;
    int saved = errno;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
        errno = saved;
        return fd;
    }
    const struct link *l = link_count == 0 ? NULL : find(&st);
    if (l == NULL) {
        /* An empty file of a real size looks like a placeholder the list missed. */
        if (log_on && st.st_size >= (1 << 20) && st.st_blocks == 0 && unlisted_logged < MAX_UNLISTED_LOGS) {
            unlisted_logged++;
            say("empty file not in the list: %s (dev %llu ino %llu)", short_path(path),
                (unsigned long long) st.st_dev, (unsigned long long) st.st_ino);
        }
        errno = saved;
        return fd;
    }
    if (flags & (O_TRUNC | O_CREAT)) {
        say("#%u opened to create or empty it, left alone: %s", l->index, short_path(path));
        errno = saved;
        return fd;
    }
    int real = fetch(l->index);
    if (real >= 0) {
        int fd_flags = fcntl(fd, F_GETFD);
        int status_flags = fcntl(fd, F_GETFL);
        /* dup3 keeps the descriptor number the caller already has. */
        if (dup3(real, fd, (fd_flags & FD_CLOEXEC) ? O_CLOEXEC : 0) == fd) {
            if (status_flags >= 0) fcntl(fd, F_SETFL, status_flags & (O_APPEND | O_NONBLOCK));
            say("#%u real file in place%s: %s", l->index,
                (flags & O_ACCMODE) != O_RDONLY ? " (asked for writing, given read-only)" : "", short_path(path));
        } else {
            say("#%u could not swap in the real file (errno %d): %s", l->index, errno, short_path(path));
        }
        close(real);
    } else {
        say("#%u the add-on did not hand over the file (errno %d): %s", l->index, errno, short_path(path));
    }
    errno = saved;
    return fd;
}

static mode_t mode_arg(int flags, va_list ap) {
    if ((flags & O_CREAT) != 0 || (flags & O_TMPFILE) == O_TMPFILE) return (mode_t) va_arg(ap, int);
    return 0;
}

__attribute__((visibility("default"))) int open(const char *path, int flags, ...) {
    pthread_once(&load_once, load);
    va_list ap;
    va_start(ap, flags);
    mode_t mode = mode_arg(flags, ap);
    va_end(ap);
    if (real_open == NULL) {
        errno = ENOSYS;
        return -1;
    }
    return swap_in(real_open(path, flags, mode), flags, path);
}

__attribute__((visibility("default"))) int open64(const char *path, int flags, ...) {
    pthread_once(&load_once, load);
    va_list ap;
    va_start(ap, flags);
    mode_t mode = mode_arg(flags, ap);
    va_end(ap);
    open_fn f = real_open64 != NULL ? real_open64 : real_open;
    if (f == NULL) {
        errno = ENOSYS;
        return -1;
    }
    return swap_in(f(path, flags, mode), flags, path);
}

__attribute__((visibility("default"))) int openat(int dirfd, const char *path, int flags, ...) {
    pthread_once(&load_once, load);
    va_list ap;
    va_start(ap, flags);
    mode_t mode = mode_arg(flags, ap);
    va_end(ap);
    if (real_openat == NULL) {
        errno = ENOSYS;
        return -1;
    }
    return swap_in(real_openat(dirfd, path, flags, mode), flags, path);
}

__attribute__((visibility("default"))) int openat64(int dirfd, const char *path, int flags, ...) {
    pthread_once(&load_once, load);
    va_list ap;
    va_start(ap, flags);
    mode_t mode = mode_arg(flags, ap);
    va_end(ap);
    openat_fn f = real_openat64 != NULL ? real_openat64 : real_openat;
    if (f == NULL) {
        errno = ENOSYS;
        return -1;
    }
    return swap_in(f(dirfd, path, flags, mode), flags, path);
}

/* Fortified variants that bionic headers route open() to. */
__attribute__((visibility("default"))) int __open_2(const char *path, int flags) {
    pthread_once(&load_once, load);
    if (real___open_2 != NULL) return swap_in(real___open_2(path, flags), flags, path);
    if (real_open == NULL) {
        errno = ENOSYS;
        return -1;
    }
    return swap_in(real_open(path, flags, 0), flags, path);
}

__attribute__((visibility("default"))) int __openat_2(int dirfd, const char *path, int flags) {
    pthread_once(&load_once, load);
    if (real___openat_2 != NULL) return swap_in(real___openat_2(dirfd, path, flags), flags, path);
    if (real_openat == NULL) {
        errno = ENOSYS;
        return -1;
    }
    return swap_in(real_openat(dirfd, path, flags, 0), flags, path);
}

/* glibc's fortified 64-bit names (x86_64 Wine); bionic has none, so they are unused there. */
__attribute__((visibility("default"))) int __open64_2(const char *path, int flags) {
    pthread_once(&load_once, load);
    if (real___open64_2 != NULL) return swap_in(real___open64_2(path, flags), flags, path);
    open_fn f = real_open64 != NULL ? real_open64 : real_open;
    if (f == NULL) {
        errno = ENOSYS;
        return -1;
    }
    return swap_in(f(path, flags, 0), flags, path);
}

__attribute__((visibility("default"))) int __openat64_2(int dirfd, const char *path, int flags) {
    pthread_once(&load_once, load);
    if (real___openat64_2 != NULL) return swap_in(real___openat64_2(dirfd, path, flags), flags, path);
    openat_fn f = real_openat64 != NULL ? real_openat64 : real_openat;
    if (f == NULL) {
        errno = ENOSYS;
        return -1;
    }
    return swap_in(f(dirfd, path, flags, 0), flags, path);
}

#if defined(__x86_64__)
/*
 * Locale for the emulated Wine. Android's C library knows only the "C"
 * locale, so setlocale(LC_ALL, "") with LC_ALL=ja_JP.UTF-8 ends up as "C"
 * or "C.UTF-8", and Wine then runs games with a Western code page: Japanese
 * text comes out as "‚Ì" garbage. When the system answer is "C" and LC_ALL
 * names a real locale, Wine is told that name. Wine only reads the name to
 * pick its own Windows locale tables; nothing else changes.
 */
typedef char *(*setlocale_fn)(int, const char *);
static setlocale_fn real_setlocale;
static char wanted_locale[64];

static int is_c_locale(const char *name) {
    return name == NULL || name[0] == 0 || strcmp(name, "C") == 0 || strncmp(name, "C.", 2) == 0
           || strcmp(name, "POSIX") == 0;
}

__attribute__((visibility("default"))) char *setlocale(int category, const char *locale) {
    if (real_setlocale == NULL) real_setlocale = (setlocale_fn) dlsym(RTLD_NEXT, "setlocale");
    char *result = real_setlocale != NULL ? real_setlocale(category, locale) : NULL;
    if (locale != NULL && locale[0] != 0) return result; /* an explicit locale, such as "C": as asked */
    const char *env = getenv("LC_ALL");
    if (env == NULL || is_c_locale(env) || strlen(env) >= sizeof(wanted_locale) || !is_c_locale(result)) {
        return result;
    }
    if (wanted_locale[0] == 0) {
        strcpy(wanted_locale, env);
        say("locale: system gave %s, Wine gets %s", result != NULL ? result : "(none)", wanted_locale);
    }
    return wanted_locale;
}
#endif
