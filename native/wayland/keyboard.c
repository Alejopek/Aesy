#define _GNU_SOURCE
#include "internal.h"
#include "generated/virtual-keyboard-unstable-v1-client.h"
#include <fcntl.h>
#include <linux/input-event-codes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>
#include <xkbcommon/xkbcommon.h>

/* X11 limita el código XKB (evdev + 8) a 255. Reutilizamos las teclas I208..I255. */
enum { FIRST = KEY_PLAYCD, SLOTS = 256 - 8 - FIRST, SHIFTED = 128 };
static_assert(SLOTS >= 48);

uint32_t wl_decode(const uint8_t **cursor, const uint8_t *end) {
    uint32_t c = *(*cursor)++;
    if (c < 128) return c;
    if (c < 0xc2 || c > 0xf4) return 0;
    int n = c < 0xe0 ? 1 : c < 0xf0 ? 2 : 3;
    uint32_t min = n == 1 ? 128 : n == 2 ? 2048 : 65536;
    c &= 0x7fU >> (n + 1);
    for (int i = 0; i < n; i++) {
        if (*cursor == end || (**cursor & 0xc0) != 0x80) return 0;
        c = c * 64 + (*(*cursor)++ & 63);
    }
    if (c < min || (c >= 0xd800 && c <= 0xdfff) || c > 0x10ffff) return 0;
    return c;
}

static void quiet(struct xkb_context *, enum xkb_log_level, const char *, va_list) {}

static bool lookup(aesy_wl *w, struct xkb_keymap *map) {
    const char *names[] = {XKB_MOD_NAME_SHIFT, XKB_MOD_NAME_CTRL, XKB_MOD_NAME_ALT, XKB_MOD_NAME_LOGO};
    for (unsigned i = 0; i < 4; i++) {
        xkb_mod_index_t m = xkb_keymap_mod_get_index(map, names[i]);
        if (m >= 32) return false;
        w->masks[i] = 1U << m;
    }
    for (unsigned code = KEY_1; code <= KEY_SPACE; code++) {
        for (unsigned level = 0; level < 2; level++) {
            const xkb_keysym_t *syms;
            if (xkb_keymap_key_get_syms_by_level(map, code + 8, 0, level, &syms) != 1) continue;
            uint32_t cp = xkb_keysym_to_utf32(*syms);
            if (cp >= 32 && cp <= 126 && !w->ascii[cp])
                w->ascii[cp] = (uint8_t)(code | (level ? SHIFTED : 0));
        }
    }
    w->ascii['\t'] = KEY_TAB;
    w->ascii['\n'] = w->ascii['\r'] = KEY_ENTER;
    w->ascii['\b'] = KEY_BACKSPACE;
    w->ascii[27] = KEY_ESC;
    w->ascii[127] = KEY_DELETE;
    for (unsigned i = 32; i <= 126; i++) if (!w->ascii[i]) return false;
    return true;
}

static int keymap(aesy_wl *w, const uint32_t *points, unsigned n) {
    char spec[8192];
    FILE *stream = fmemopen(spec, sizeof(spec), "w");
    if (!stream) return AESY_WL_E_IO;
    fprintf(stream,
        "xkb_keymap { xkb_keycodes { include \"evdev\" }; "
        "xkb_types { include \"complete\" }; xkb_compatibility { include \"complete\" }; "
        "xkb_symbols { include \"pc+us+inet(evdev)\" ");
    for (unsigned i = 0; i < n; i++)
        fprintf(stream, "replace key <I%u> { type=\"ONE_LEVEL\", [ 0x%08x ] }; ",
                FIRST + i + 8, xkb_utf32_to_keysym(points[i]));
    fprintf(stream, "}; };");
    bool failed = ferror(stream);
    if (fclose(stream) || failed) return AESY_WL_E_IO;

    struct xkb_context *ctx = xkb_context_new(XKB_CONTEXT_NO_ENVIRONMENT_NAMES);
    if (!ctx) return AESY_WL_E_IO;
    xkb_context_set_log_fn(ctx, quiet);
    struct xkb_keymap *map = xkb_keymap_new_from_string(ctx, spec, XKB_KEYMAP_FORMAT_TEXT_V1, 0);
    xkb_context_unref(ctx);
    if (!map) return AESY_WL_E_IO;
    char *s = lookup(w, map) ? xkb_keymap_get_as_string(map, XKB_KEYMAP_FORMAT_TEXT_V1) : NULL;
    xkb_keymap_unref(map);
    if (!s) return AESY_WL_E_IO;
    size_t size = strlen(s) + 1;
    int fd = memfd_create("aesy-xkb", MFD_CLOEXEC | MFD_ALLOW_SEALING);
    int seals = F_SEAL_SEAL | F_SEAL_SHRINK | F_SEAL_GROW | F_SEAL_WRITE;
    bool ok = fd >= 0 && size <= UINT32_MAX && write(fd, s, size) == (ssize_t)size &&
              fcntl(fd, F_ADD_SEALS, seals) == 0 && lseek(fd, 0, SEEK_SET) == 0;
    free(s);
    if (ok) {
        zwp_virtual_keyboard_v1_keymap(w->keyboard, WL_KEYBOARD_KEYMAP_FORMAT_XKB_V1, fd, (uint32_t)size);
        w->mapped = true;
    }
    if (fd >= 0) close(fd);
    return ok ? 0 : AESY_WL_E_IO;
}

static void tap(aesy_wl *w, uint32_t code, uint32_t mods) {
    uint32_t mask = 0, t = (uint32_t)(wl_now_ns() / 1000000);
    for (unsigned i = 0; i < 4; i++) if (mods & (1U << i)) mask |= w->masks[i];
    if (mask) zwp_virtual_keyboard_v1_modifiers(w->keyboard, mask, 0, 0, 0);
    zwp_virtual_keyboard_v1_key(w->keyboard, t, code, WL_KEYBOARD_KEY_STATE_PRESSED);
    zwp_virtual_keyboard_v1_key(w->keyboard, t, code, WL_KEYBOARD_KEY_STATE_RELEASED);
    if (mask) zwp_virtual_keyboard_v1_modifiers(w->keyboard, 0, 0, 0, 0);
}

int32_t aesy_wl_key(aesy_wl *w, uint32_t code, uint32_t mods) {
    int rc = wl_ready(w, AESY_WL_KEYBOARD);
    if (rc) return rc;
    if (!code || code >= FIRST || mods > 15) return AESY_WL_E_ARG;
    if (!w->mapped && keymap(w, NULL, 0)) return AESY_WL_E_IO;
    tap(w, code, mods);
    return wl_flush_requests(w);
}

static unsigned slot(const uint32_t *points, unsigned n, uint32_t cp) {
    unsigned i = 0;
    while (i < n && points[i] < cp) i++;
    return i;
}

int32_t aesy_wl_type(aesy_wl *w, const uint8_t *s, size_t len, uint32_t mods) {
    int rc = wl_ready(w, AESY_WL_KEYBOARD);
    if (rc) return rc;
    if (len > AESY_WL_TYPE_MAX || (!s && len) || mods > 15) return AESY_WL_E_ARG;
    if (!len) return 0;
    const uint8_t *end = s + len;
    for (const uint8_t *p = s; p < end;) {
        uint32_t c = wl_decode(&p, end);
        if (!c || (c < 32 && c != 27 && c != '\t' && c != '\n' && c != '\r' && c != '\b'))
            return AESY_WL_E_ARG;
    }
    while (s < end) {
        uint32_t points[SLOTS];
        unsigned n = 0;
        const uint8_t *limit = s;
        while (limit < end && n < SLOTS) {
            uint32_t cp = wl_decode(&limit, end);
            if (cp < 128) continue;
            /* El mapa también puede llegar a otros clientes. No codificar el orden del texto. */
            unsigned i = slot(points, n, cp);
            if (i == n || points[i] != cp) {
                memmove(points + i + 1, points + i, (n - i) * sizeof(*points));
                points[i] = cp;
                n++;
            }
        }
        if ((!w->mapped || n) && keymap(w, points, n)) {
            rc = AESY_WL_E_IO;
            break;
        }
        while (s < limit) {
            uint32_t cp = wl_decode(&s, limit);
            if (cp >= 128) {
                tap(w, FIRST + slot(points, n, cp), mods);
            } else {
                uint8_t key = w->ascii[cp];
                tap(w, key & 127, mods | (key & SHIFTED ? AESY_WL_SHIFT : 0));
            }
        }
    }
    int flush = wl_flush_requests(w);
    return flush ? flush : rc;
}
