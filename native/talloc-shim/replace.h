/* Minimal stand-in for Samba's generated replace.h, enough to build talloc.c for Android. */
#ifndef PPS_TALLOC_REPLACE_H
#define PPS_TALLOC_REPLACE_H
#include <errno.h>
#include <limits.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <unistd.h>
#define HAVE_SYS_AUXV_H 1
#define HAVE_GETAUXVAL 1
#define HAVE_INTPTR_T 1
#define HAVE_VA_COPY 1
#define HAVE_CONSTRUCTOR_ATTRIBUTE 1
#define TALLOC_BUILD_VERSION_MAJOR 2
#define TALLOC_BUILD_VERSION_MINOR 5
#define TALLOC_BUILD_VERSION_RELEASE 0
#define _PUBLIC_ __attribute__((visibility("default")))
#ifndef MIN
#define MIN(a, b) ((a) < (b) ? (a) : (b))
#endif
#ifndef MAX
#define MAX(a, b) ((a) > (b) ? (a) : (b))
#endif
/* Android has no memset_explicit; the barrier stops the compiler dropping the write. */
static inline void *memset_explicit(void *p, int c, size_t n) {
    memset(p, c, n);
    __asm__ __volatile__("" : : "r"(p) : "memory");
    return p;
}
#endif
