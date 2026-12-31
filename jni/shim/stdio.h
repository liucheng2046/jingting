#ifndef SHIM_STDIO_H
#define SHIM_STDIO_H
#include <stddef.h>
#include <stdarg.h>
typedef struct FILE FILE;
int snprintf(char*, size_t, const char*, ...);
#endif
