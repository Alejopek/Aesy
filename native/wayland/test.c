#define _GNU_SOURCE
#include "aesy_wayland.h"
#include "generated/ext-data-control-v1-server.h"
#include "generated/wlr-data-control-unstable-v1-server.h"
#include "generated/virtual-keyboard-unstable-v1-server.h"
#include "generated/wlr-virtual-pointer-unstable-v1-server.h"
#include <assert.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input-event-codes.h>
#include <math.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include <xkbcommon/xkbcommon.h>

#define TEXT "ñá€日😀"
#define MIME "text/plain;charset=utf-8"
#define HINT "x-kde-passwordManagerHint"
#define BYTES(s) (const uint8_t *)(s), sizeof(s) - 1
enum { FULL, WLR, NONE };
static uint8_t large[AESY_WL_CLIP_MAX + 1], buf[AESY_WL_CLIP_MAX];
static int channel;
static char ascii[95];
static const uint32_t unicode[] = {0xf1, 0xe1, 0x20ac, 0x65e5, 0x1f600};
static const struct {
    uint32_t code;
    xkb_keysym_t sym;
} preserved[] = {
    {KEY_BACKSPACE, XKB_KEY_BackSpace}, {KEY_TAB, XKB_KEY_Tab},
    {KEY_UP, XKB_KEY_Up}, {KEY_DOWN, XKB_KEY_Down},
    {KEY_LEFT, XKB_KEY_Left}, {KEY_RIGHT, XKB_KEY_Right},
    {KEY_PAGEUP, XKB_KEY_Page_Up}, {KEY_PAGEDOWN, XKB_KEY_Page_Down},
    {KEY_HOME, XKB_KEY_Home}, {KEY_END, XKB_KEY_End},
    {KEY_ENTER, XKB_KEY_Return}, {KEY_DELETE, XKB_KEY_Delete},
    {KEY_ESC, XKB_KEY_Escape}, {KEY_SCROLLLOCK, XKB_KEY_Scroll_Lock},
    {KEY_SYSRQ, XKB_KEY_Print}, {KEY_SYSRQ, XKB_KEY_Sys_Req},
    {KEY_F1, XKB_KEY_F1}, {KEY_F2, XKB_KEY_F2}, {KEY_F3, XKB_KEY_F3},
    {KEY_F4, XKB_KEY_F4}, {KEY_F5, XKB_KEY_F5}, {KEY_F6, XKB_KEY_F6},
    {KEY_F7, XKB_KEY_F7}, {KEY_F8, XKB_KEY_F8}, {KEY_F9, XKB_KEY_F9},
    {KEY_F10, XKB_KEY_F10}, {KEY_F11, XKB_KEY_F11}, {KEY_F12, XKB_KEY_F12},
    {KEY_LEFTSHIFT, XKB_KEY_Shift_L}, {KEY_RIGHTSHIFT, XKB_KEY_Shift_R},
    {KEY_LEFTCTRL, XKB_KEY_Control_L}, {KEY_RIGHTCTRL, XKB_KEY_Control_R},
    {KEY_LEFTALT, XKB_KEY_Alt_L}, {KEY_RIGHTALT, XKB_KEY_Alt_R},
    {KEY_LEFTMETA, XKB_KEY_Super_L}, {KEY_RIGHTMETA, XKB_KEY_Super_R},
    {KEY_CAPSLOCK, XKB_KEY_Caps_Lock}, {KEY_NUMLOCK, XKB_KEY_Num_Lock}
};
enum { PRESERVED = sizeof(preserved) / sizeof(*preserved), AFTER_UNICODE = 303,
       SPECIAL = AFTER_UNICODE + sizeof(ascii), TOTAL_KEYS = SPECIAL + PRESERVED };

static void signal_peer(void) {
    assert(write(channel, ".", 1) == 1);
}

static void wait_peer(void) {
    char b;
    assert(read(channel, &b, 1) == 1 && b == '.');
}

static int64_t ms(void) {
    struct timespec t;
    assert(clock_gettime(CLOCK_MONOTONIC, &t) == 0);
    return t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

static struct {
    struct wl_display *display;
    struct wl_resource *seat, *device, *source;
    struct xkb_state *state;
    uint32_t mask, pressed;
    uint32_t physical[sizeof(ascii)];
    unsigned batches;
    unsigned keys, frames, axes, offers, destroyed;
    bool ext, motion, button, text, hint;
    char marker[64];
    int fd;
} f;

/* La última tanda solo ocupa cuatro posiciones. Revisar también los mapas llenos. */
static void check_layout(struct xkb_state *before, struct xkb_state *after) {
    const uint32_t masks[] = {1, 4, 8, 64, 0};
    for (unsigned i = 0; i < sizeof(masks) / sizeof(*masks); i++) {
        xkb_state_update_mask(before, masks[i], 0, 0, 0, 0, 0);
        xkb_state_update_mask(after, masks[i], 0, 0, 0, 0, 0);
        for (unsigned code = KEY_ESC; code <= KEY_RIGHTMETA; code++)
            assert(xkb_state_key_get_one_sym(before, code + 8) ==
                   xkb_state_key_get_one_sym(after, code + 8));
    }
}

static void map_received(int fd, uint32_t size) {
    int seals = F_SEAL_SHRINK | F_SEAL_GROW | F_SEAL_WRITE | F_SEAL_SEAL;
    assert((fcntl(fd, F_GET_SEALS) & seals) == seals);
    assert(!f.mask && !f.pressed && size > 1);
    if (f.keys >= 203 && f.keys < AFTER_UNICODE) {
        assert(f.keys == 203 + 48 * f.batches);
        f.batches++;
    }
    char *s = mmap(NULL, size, PROT_READ, MAP_PRIVATE, fd, 0);
    assert(s != MAP_FAILED && s[size - 1] == 0);
    struct xkb_context *ctx = xkb_context_new(0);
    assert(ctx);
    struct xkb_keymap *map = xkb_keymap_new_from_string(ctx, s, XKB_KEYMAP_FORMAT_TEXT_V1, 0);
    assert(map);
    struct xkb_state *before = f.state;
    f.state = xkb_state_new(map);
    assert(f.state);
    if (before) check_layout(before, f.state);
    xkb_state_unref(before);
    xkb_keymap_unref(map);
    xkb_context_unref(ctx);
    munmap(s, size);
    close(fd);
}

static void key_received(uint32_t code, uint32_t state) {
    assert(f.state && code <= 247);
    if (state == WL_KEYBOARD_KEY_STATE_RELEASED) {
        assert(f.pressed && f.pressed == code);
        f.pressed = 0;
        f.keys++;
        return;
    }
    assert(state == WL_KEYBOARD_KEY_STATE_PRESSED && !f.pressed && code);
    f.pressed = code;
    uint32_t cp = xkb_state_key_get_utf32(f.state, code + 8);
    xkb_keysym_t sym = xkb_state_key_get_one_sym(f.state, code + 8);
    if (f.keys < 95) {
        assert(cp == 32 + f.keys);
        f.physical[f.keys] = code;
        if (cp == '*') assert(code == KEY_8);
    } else if (f.keys < 100) {
        assert(cp == unicode[f.keys - 95]);
    } else if (f.keys == 100) {
        assert(code == KEY_C && sym == XKB_KEY_c && cp == 3);
        assert(xkb_state_mod_name_is_active(f.state, XKB_MOD_NAME_CTRL, XKB_STATE_MODS_DEPRESSED) == 1);
    } else if (f.keys == 101) {
        assert(code == KEY_LEFT && sym == XKB_KEY_Left && f.mask == 0);
    } else if (f.keys == 102) {
        assert(code == KEY_F1 && sym == XKB_KEY_F1 && f.mask == (8 | 64));
    } else if (f.keys < 203) {
        assert(cp == unicode[(f.keys - 103) % 5]);
    } else if (f.keys < AFTER_UNICODE) {
        assert(cp == 0x100 + f.keys - 203);
    } else if (f.keys < SPECIAL) {
        unsigned i = f.keys - AFTER_UNICODE;
        assert(cp == 32 + i && code == f.physical[i]);
    } else {
        unsigned i = f.keys - SPECIAL;
        assert(i < PRESERVED && code == preserved[i].code && sym == preserved[i].sym);
    }
}

static int request(const void *, void *target, uint32_t, const struct wl_message *msg,
                   union wl_argument *a);

static struct wl_resource *resource(struct wl_client *client, const struct wl_interface *iface,
                                    uint32_t id) {
    struct wl_resource *r = wl_resource_create(client, iface, 1, id);
    assert(r);
    wl_resource_set_dispatcher(r, request, NULL, NULL, NULL);
    return r;
}

static void bind_global(struct wl_client *client, void *data, uint32_t version, uint32_t id) {
    const struct wl_interface *iface = data;
    assert(version == 1);
    struct wl_resource *r = resource(client, iface, id);
    if (iface == &wl_seat_interface) {
        f.seat = r;
        wl_seat_send_capabilities(r, WL_SEAT_CAPABILITY_POINTER | WL_SEAT_CAPABILITY_KEYBOARD);
    }
    if (iface == &zwlr_data_control_manager_v1_interface) assert(!f.ext);
}

static int request(const void *, void *target, uint32_t, const struct wl_message *msg,
                   union wl_argument *a) {
    struct wl_resource *r = target;
    struct wl_client *client = wl_resource_get_client(r);
    const char *name = msg->name;
    if (!strcmp(name, "destroy")) {
        if (strstr(wl_resource_get_class(r), "_offer_")) f.destroyed++;
        if (r == f.source) f.source = NULL;
        wl_resource_destroy(r);
    } else if (!strcmp(name, "create_virtual_pointer")) {
        assert((void *)a[0].o == f.seat);
        resource(client, &zwlr_virtual_pointer_v1_interface, a[1].n);
    } else if (!strcmp(name, "motion")) {
        assert(f.frames == 0 && !f.motion);
        assert(wl_fixed_to_double(a[1].f) == 2.25 && wl_fixed_to_double(a[2].f) == -7.5);
        f.motion = true;
    } else if (!strcmp(name, "axis")) {
        assert(f.frames == 1 && a[1].u <= 1 && !(f.axes & (1U << a[1].u)));
        assert(wl_fixed_to_double(a[2].f) == (a[1].u == WL_POINTER_AXIS_VERTICAL_SCROLL ? 3 : -4));
        f.axes |= 1U << a[1].u;
    } else if (!strcmp(name, "button")) {
        assert(!f.button && (f.frames == 2 || f.frames == 3));
        assert(a[1].u == BTN_LEFT && a[2].u == 3 - f.frames);
        f.button = true;
    } else if (!strcmp(name, "frame")) {
        assert(f.frames < 4 && (f.frames == 0 ? f.motion : f.frames == 1 ? f.axes == 3 : f.button));
        f.button = false;
        f.frames++;
    } else if (!strcmp(name, "create_virtual_keyboard")) {
        assert((void *)a[0].o == f.seat);
        resource(client, &zwp_virtual_keyboard_v1_interface, a[1].n);
    } else if (!strcmp(name, "keymap")) {
        assert(a[0].u == WL_KEYBOARD_KEYMAP_FORMAT_XKB_V1);
        map_received(a[1].h, a[2].u);
    } else if (!strcmp(name, "modifiers")) {
        assert(f.state && !f.pressed && !a[1].u && !a[2].u && !a[3].u);
        assert(!f.mask || !a[0].u);
        f.mask = a[0].u;
        xkb_state_update_mask(f.state, f.mask, 0, 0, 0, 0, 0);
    } else if (!strcmp(name, "key")) {
        key_received(a[1].u, a[2].u);
    } else if (!strcmp(name, "get_data_device")) {
        assert((void *)a[1].o == f.seat && !f.device);
        f.device = resource(client, f.ext ? &ext_data_control_device_v1_interface :
                                            &zwlr_data_control_device_v1_interface, a[0].n);
    } else if (!strcmp(name, "create_data_source")) {
        resource(client, f.ext ? &ext_data_control_source_v1_interface :
                                 &zwlr_data_control_source_v1_interface, a[0].n);
        f.text = false;
        f.marker[0] = 0;
    } else if (!strcmp(name, "offer")) {
        if (!strcmp(a[0].s, MIME)) f.text = true;
        if (!strncmp(a[0].s, "application/x-aesy-", strlen("application/x-aesy-"))) {
            assert(strlen(a[0].s) < sizeof(f.marker));
            strcpy(f.marker, a[0].s);
        }
    } else if (!strcmp(name, "set_selection")) {
        assert(r == f.device && a[0].o && f.text && f.marker[0]);
        f.source = (void *)a[0].o;
    } else if (!strcmp(name, "receive")) {
        assert(f.fd == -1 && (!strcmp(a[0].s, f.ext ? MIME : "UTF8_STRING") ||
                              !strcmp(a[0].s, HINT)));
        f.hint = !strcmp(a[0].s, HINT);
        f.fd = a[1].h;
    } else assert(false);
    return 0;
}

static void pump(void) {
    wl_display_flush_clients(f.display);
    assert(wl_event_loop_dispatch(wl_display_get_event_loop(f.display), 4000) == 0);
}
#define UNTIL(condition) do { while (!(condition)) pump(); } while (0)
#define SEND(method, ...) do { if (f.ext) ext_data_control_##method(__VA_ARGS__); \
                               else zwlr_data_control_##method(__VA_ARGS__); } while (0)

static void offer(const char *extra) {
    struct wl_resource *o = resource(wl_resource_get_client(f.device),
        f.ext ? &ext_data_control_offer_v1_interface : &zwlr_data_control_offer_v1_interface, 0);
    f.offers++;
    SEND(device_v1_send_data_offer, f.device, o);
    SEND(offer_v1_send_offer, o, "image/png");
    if (f.ext) SEND(offer_v1_send_offer, o, "text/plain");
    SEND(offer_v1_send_offer, o, f.ext ? MIME : "UTF8_STRING");
    if (extra) SEND(offer_v1_send_offer, o, extra);
    SEND(device_v1_send_selection, f.device, o);
    wl_display_flush_clients(f.display);
}

static int receive_fd(bool hint) {
    UNTIL(f.fd >= 0 || f.offers == f.destroyed);
    assert(f.fd >= 0 && f.hint == hint);
    int fd = f.fd;
    f.fd = -1;
    return fd;
}

static void write_data(int fd, const uint8_t *data, size_t n) {
    while (n) {
        ssize_t count = write(fd, data, n);
        assert(count > 0);
        n -= (size_t)count;
        data += count;
    }
    close(fd);
}

static void settled(void) {
    UNTIL(f.destroyed == f.offers || f.fd >= 0);
    assert(f.fd == -1);
    signal_peer();
    wait_peer();
}

static int paste(bool closed) {
    int p[2];
    assert(pipe2(p, O_CLOEXEC) == 0);
    if (closed) close(p[0]);
    SEND(source_v1_send_send, f.source, MIME, p[1]);
    close(p[1]);
    wl_display_flush_clients(f.display);
    return closed ? -1 : p[0];
}

static void check_paste(int fd, const uint8_t *data, size_t n) {
    size_t pos = 0;
    while (pos < n) {
        ssize_t got = read(fd, buf + pos, n - pos);
        assert(got > 0);
        pos += (size_t)got;
    }
    uint8_t last;
    assert(!memcmp(data, buf, n) && read(fd, &last, 1) == 0);
    close(fd);
}

static void server_clip(void) {
    offer(NULL);
    write_data(receive_fd(false), BYTES(TEXT));
    settled();
    UNTIL(f.source);
    offer(f.marker);
    paste(true);
    check_paste(paste(false), BYTES(TEXT));
    settled();
    if (!f.ext) return;

    offer(HINT);
    write_data(receive_fd(true), BYTES("secret"));
    settled();
    offer(HINT);
    write_data(receive_fd(true), BYTES("normal"));
    write_data(receive_fd(false), BYTES(TEXT));
    settled();
    offer(NULL);
    write_data(receive_fd(false), BYTES("\xf4\x90\x80\x80"));
    settled();
    offer(NULL);
    write_data(receive_fd(false), large, sizeof(large));
    settled();
    offer(NULL);
    write_data(receive_fd(false), large, sizeof(buf));
    settled();
    offer(NULL);
    int old = receive_fd(false);
    assert(write(old, "old", 3) == 3);
    int queued;
    do {
        assert(ioctl(old, FIONREAD, &queued) == 0);
        if (queued) usleep(1000);
    } while (queued);
    offer(NULL);
    write_data(receive_fd(false), BYTES(TEXT));
    settled();
    struct pollfd p = {old, 0, 0};
    assert(poll(&p, 1, 0) == 1 && (p.revents & POLLERR));
    close(old);

    SEND(source_v1_send_cancelled, f.source);
    wl_display_flush_clients(f.display);
    UNTIL(!f.source);
    signal_peer();
    UNTIL(f.source);
    check_paste(paste(false), large, sizeof(buf));
    int sink = paste(false);
    offer(HINT);
    int writer = receive_fd(true);
    int64_t start = ms();
    UNTIL(f.destroyed == f.offers || f.fd >= 0);
    assert(f.fd < 0);
    struct pollfd stuck[] = {{sink, 0, 0}, {writer, 0, 0}};
    assert(poll(stuck, 2, 500) >= 1);
    assert(poll(stuck, 2, 500) == 2);
    assert((stuck[0].revents & POLLHUP) && (stuck[1].revents & POLLERR));
    int64_t elapsed = ms() - start;
    assert(elapsed >= 1850 && elapsed < 3000);
    printf("OK EN-3 plazos simultáneos de lectura y escritura en %lld ms\n", (long long)elapsed);
    close(writer);
    close(sink);
    signal_peer();
    wait_peer();
    offer(NULL);
    int interrupted = receive_fd(false);
    assert(write(interrupted, "x", 1) == 1);
    f.fd = interrupted;
}

static void advertise(const struct wl_interface *iface) {
    assert(wl_global_create(f.display, iface, 1, (void *)iface, bind_global));
}

static void server(int mode) {
    f.fd = -1;
    f.ext = mode == FULL;
    f.display = wl_display_create();
    assert(f.display && wl_display_add_socket(f.display, "aesy-test") == 0);
    advertise(&wl_seat_interface);
    if (mode != NONE) advertise(&zwlr_data_control_manager_v1_interface);
    if (mode == FULL) {
        advertise(&ext_data_control_manager_v1_interface);
        advertise(&zwlr_virtual_pointer_manager_v1_interface);
        advertise(&zwp_virtual_keyboard_manager_v1_interface);
    }
    signal_peer();
    if (mode == NONE) {
        UNTIL(f.seat);
        wait_peer();
    } else {
        UNTIL(f.device);
        if (mode == FULL) {
            UNTIL(f.keys == TOTAL_KEYS && f.frames == 4 && !f.mask && !f.pressed);
            assert(f.batches == 3);
        }
        server_clip();
    }
    wl_display_destroy_clients(f.display);
    wl_display_destroy(f.display);
    if (f.fd >= 0) close(f.fd);
    xkb_state_unref(f.state);
}

static void drive(aesy_wl *w) {
    struct pollfd p[2] = {{aesy_wl_fd(w), POLLIN, 0}, {channel, POLLIN, 0}};
    for (;;) {
        assert(poll(p, 2, 4000) > 0);
        if (p[0].revents) assert(aesy_wl_dispatch(w) == 0);
        if (p[1].revents) {
            wait_peer();
            return;
        }
    }
}

static void expect(aesy_wl *w, const uint8_t *data, size_t len) {
    drive(w);
    if (len) assert(aesy_wl_clipboard(w, buf, len - 1) == AESY_WL_E_SPACE);
    assert(aesy_wl_clipboard(w, buf, sizeof(buf)) == (int64_t)len);
    if (len) assert(!memcmp(buf, data, len));
    assert(aesy_wl_clipboard(w, buf, sizeof(buf)) == 0);
    signal_peer();
}

static void input(aesy_wl *w) {
    assert(aesy_wl_move(w, NAN, 0) == AESY_WL_E_ARG);
    assert(aesy_wl_scroll(w, INFINITY, 1) == AESY_WL_E_ARG);
    assert(aesy_wl_button(w, BTN_LEFT, 2) == AESY_WL_E_ARG);
    assert(!aesy_wl_move(w, 2.25, -7.5));
    assert(!aesy_wl_scroll(w, -4, 3));
    assert(!aesy_wl_button(w, BTN_LEFT, 1));
    assert(!aesy_wl_button(w, BTN_LEFT, 0));
    assert(aesy_wl_type(w, BYTES("a\xed\xa0\x80"), AESY_WL_CTRL) == AESY_WL_E_ARG);
    assert(aesy_wl_type(w, large, AESY_WL_TYPE_MAX + 1, 0) == AESY_WL_E_ARG);
    assert(aesy_wl_type(w, BYTES("a\x01"), AESY_WL_SHIFT) == AESY_WL_E_ARG);
    assert(aesy_wl_key(w, 200, 0) == AESY_WL_E_ARG);
    assert(aesy_wl_key(w, 247, 0) == AESY_WL_E_ARG);
    assert(aesy_wl_key(w, 248, 0) == AESY_WL_E_ARG);
    assert(!aesy_wl_type(w, (const uint8_t *)ascii, sizeof(ascii), 0));
    assert(!aesy_wl_type(w, BYTES(TEXT), 0));
    assert(!aesy_wl_type(w, BYTES("c"), AESY_WL_CTRL));
    assert(!aesy_wl_key(w, KEY_LEFT, 0));
    assert(!aesy_wl_key(w, KEY_F1, AESY_WL_ALT | AESY_WL_META));
    uint8_t repeated[20 * (sizeof(TEXT) - 1)];
    for (unsigned i = 0; i < 20; i++) memcpy(repeated + i * (sizeof(TEXT) - 1), BYTES(TEXT));
    assert(!aesy_wl_type(w, repeated, sizeof(repeated), 0));
    uint8_t distinct[200];
    for (unsigned i = 0; i < 100; i++) {
        distinct[i * 2] = (uint8_t)(0xc4 + i / 64);
        distinct[i * 2 + 1] = (uint8_t)(0x80 + i % 64);
    }
    assert(!aesy_wl_type(w, distinct, sizeof(distinct), 0));
    assert(!aesy_wl_type(w, (const uint8_t *)ascii, sizeof(ascii), 0));
    for (unsigned i = 0; i < PRESERVED; i++) {
        uint32_t mods = preserved[i].sym == XKB_KEY_Sys_Req ? AESY_WL_ALT : 0;
        assert(!aesy_wl_key(w, preserved[i].code, mods));
    }
}

static void client(int mode) {
    wait_peer();
    int32_t error = 99;
    aesy_wl *w = aesy_wl_open(&error);
    assert(w && !error && aesy_wl_fd(w) >= 0);
    assert(aesy_wl_features(w) == (mode == FULL ? 7 : mode == WLR ? 4 : 0));
    assert(!aesy_wl_dispatch(w));
    if (mode == FULL) input(w);
    else {
        assert(aesy_wl_move(w, 1, 1) == AESY_WL_E_UNSUPPORTED);
        assert(aesy_wl_key(w, KEY_ENTER, 0) == AESY_WL_E_UNSUPPORTED);
    }
    if (mode == NONE) {
        assert(aesy_wl_clipboard(w, buf, sizeof(buf)) == AESY_WL_E_UNSUPPORTED);
        assert(aesy_wl_set_clipboard(w, BYTES(TEXT)) == AESY_WL_E_UNSUPPORTED);
        signal_peer();
    } else {
        expect(w, BYTES(TEXT));
        assert(!aesy_wl_set_clipboard(w, BYTES(TEXT)));
        expect(w, NULL, 0);
        if (mode == FULL) {
            puts("OK movimiento, ejes, botones y frames. XKB sellado, ASCII, Unicode, Ctrl+C y teclas");
            puts("OK X11 evdev <= 247, tandas de 48, US, modificadores y teclas tras Unicode");
            expect(w, NULL, 0);
            expect(w, BYTES(TEXT));
            expect(w, NULL, 0);
            expect(w, NULL, 0);
            expect(w, large, sizeof(buf));
            expect(w, BYTES(TEXT));
            drive(w);
            assert(aesy_wl_set_clipboard(w, large, sizeof(large)) == AESY_WL_E_ARG);
            assert(aesy_wl_set_clipboard(w, BYTES("\xc0\x80")) == AESY_WL_E_ARG);
            assert(!aesy_wl_set_clipboard(w, large, sizeof(buf)));
            expect(w, NULL, 0);
            puts("OK EN-3 ext, secreto sin pedir texto, 1 MiB, reemplazo, sin eco y SIGPIPE");
        } else puts("OK wlr sin ext, lectura y escritura sin eco, sin puntero ni teclado");
    }
    struct pollfd p = {aesy_wl_fd(w), POLLIN, 0};
    int rc;
    do {
        assert(poll(&p, 1, 4000) == 1);
        rc = aesy_wl_dispatch(w);
    } while (rc == 0);
    assert(rc == AESY_WL_E_CLOSED);
    aesy_wl_close(w);
}

int main(void) {
    assert(!getenv("WAYLAND_SOCKET") && getenv("WAYLAND_DISPLAY") &&
           !strcmp(getenv("WAYLAND_DISPLAY"), "aesy-test"));
    assert(signal(SIGPIPE, SIG_DFL) != SIG_ERR);
    setbuf(stdout, NULL);
    memset(large, 'A', sizeof(large));
    for (unsigned i = 0; i < sizeof(ascii); i++) ascii[i] = (char)(32 + i);
    for (int mode = FULL; mode <= NONE; mode++) {
        int pair[2];
        assert(socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, pair) == 0);
        pid_t pid = fork();
        assert(pid >= 0);
        if (!pid) {
            close(pair[0]);
            channel = pair[1];
            server(mode);
            close(channel);
            return 0;
        }
        close(pair[1]);
        channel = pair[0];
        client(mode);
        close(channel);
        int status;
        assert(waitpid(pid, &status, 0) == pid && WIFEXITED(status) && WEXITSTATUS(status) == 0);
    }
    puts("OK sin protocolos y desconexión del compositor durante una lectura");
}
