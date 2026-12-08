/*
 * Platform shims for luashim. POSIX path keeps historical behavior; Windows
 * (MinGW) maps dynamic loading, mutexes, pipes and process wait onto Win32.
 */
#ifndef LUASHIM_PLATFORM_H
#define LUASHIM_PLATFORM_H

#if defined(_WIN32)

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <process.h>
#include <io.h>
#include <fcntl.h>
#include <direct.h>

/* MinGW GCC wants __thread; MSVC wants __declspec(thread). */
#if defined(__GNUC__)
#undef _Thread_local
#define _Thread_local __thread
#elif !defined(_Thread_local)
#define _Thread_local __declspec(thread)
#endif

/* MSVCRT uses underscored names; keep call sites portable. */
#ifndef popen
#define popen _popen
#endif
#ifndef pclose
#define pclose _pclose
#endif

typedef CRITICAL_SECTION luashim_mutex_t;
#define LUASHIM_MUTEX_INIT(m) InitializeCriticalSection(&(m))
#define LUASHIM_MUTEX_LOCK(m) EnterCriticalSection(&(m))
#define LUASHIM_MUTEX_UNLOCK(m) LeaveCriticalSection(&(m))

static inline void *luashim_dlopen(const char *path, int global) {
    (void)global; /* Windows has no RTLD_GLOBAL; extensions must link the import lib. */
    return (void *)LoadLibraryA(path);
}

static inline void *luashim_dlsym(void *h, const char *name) {
    return (void *)GetProcAddress((HMODULE)h, name);
}

static inline const char *luashim_dlerror(void) {
    static _Thread_local char buf[256];
    DWORD err = GetLastError();
    if (err == 0) {
        return NULL;
    }
    FormatMessageA(FORMAT_MESSAGE_FROM_SYSTEM | FORMAT_MESSAGE_IGNORE_INSERTS,
            NULL, err, 0, buf, (DWORD)sizeof buf, NULL);
    return buf;
}

/* Map Unix-ish wait status packing for cDecodeStatus on Windows (exit only). */
#define LUASHIM_WIFEXITED(st) 1
#define LUASHIM_WEXITSTATUS(st) ((st) & 0xff)
#define LUASHIM_WIFSIGNALED(st) 0
#define LUASHIM_WTERMSIG(st) 0

#ifndef GMTIME_R_DEFINED
static inline struct tm *gmtime_r(const time_t *t, struct tm *out) {
    return gmtime_s(out, t) == 0 ? out : NULL;
}
static inline struct tm *localtime_r(const time_t *t, struct tm *out) {
    return localtime_s(out, t) == 0 ? out : NULL;
}
#endif

#else /* POSIX */

#include <pthread.h>
#include <dlfcn.h>
#include <sys/wait.h>
#include <unistd.h>
#include <spawn.h>
#include <signal.h>

typedef pthread_mutex_t luashim_mutex_t;
#define LUASHIM_MUTEX_INIT(m) pthread_mutex_init(&(m), NULL)
/* Static initializer for file-scope mutexes */
#define LUASHIM_MUTEX_STATIC_INIT PTHREAD_MUTEX_INITIALIZER
#define LUASHIM_MUTEX_LOCK(m) pthread_mutex_lock(&(m))
#define LUASHIM_MUTEX_UNLOCK(m) pthread_mutex_unlock(&(m))

static inline void *luashim_dlopen(const char *path, int global) {
    return dlopen(path, RTLD_NOW | (global ? RTLD_GLOBAL : RTLD_LOCAL));
}
static inline void *luashim_dlsym(void *h, const char *name) {
    return dlsym(h, name);
}
static inline const char *luashim_dlerror(void) {
    return dlerror();
}

#define LUASHIM_WIFEXITED(st) WIFEXITED(st)
#define LUASHIM_WEXITSTATUS(st) WEXITSTATUS(st)
#define LUASHIM_WIFSIGNALED(st) WIFSIGNALED(st)
#define LUASHIM_WTERMSIG(st) WTERMSIG(st)

#endif /* _WIN32 */

#endif /* LUASHIM_PLATFORM_H */
