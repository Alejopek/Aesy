#ifndef AESY_PRUEBA_RATON_SEGURIDAD_H
#define AESY_PRUEBA_RATON_SEGURIDAD_H
#include <limits.h>
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

static bool aesy_prueba_wayland_seguro(void) {
    const char *display = getenv("WAYLAND_DISPLAY");
    const char *runtime = getenv("XDG_RUNTIME_DIR");
    char real_display[PATH_MAX];
    char real_runtime[PATH_MAX];
    struct stat display_stat;
    struct stat runtime_stat;
    if (getenv("WAYLAND_SOCKET")) return false;
    if (!display || strncmp(display, "/tmp/", 5) != 0) return false;
    if (!runtime || strncmp(runtime, "/tmp/", 5) != 0) return false;
    if (lstat(display, &display_stat) < 0 || !S_ISSOCK(display_stat.st_mode)) return false;
    if (lstat(runtime, &runtime_stat) < 0 || !S_ISDIR(runtime_stat.st_mode)) return false;
    if (!realpath(display, real_display) || !realpath(runtime, real_runtime)) return false;
    if (strncmp(real_display, "/tmp/", 5) != 0) return false;
    if (strncmp(real_runtime, "/tmp/", 5) != 0) return false;
    return true;
}
#endif
