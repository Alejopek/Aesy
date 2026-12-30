#define _GNU_SOURCE
#include "internal.h"
#include "generated/ext-data-control-v1-client.h"
#include "generated/wlr-data-control-unstable-v1-client.h"
#include "generated/virtual-keyboard-unstable-v1-client.h"
#include "generated/wlr-virtual-pointer-unstable-v1-client.h"
#include <errno.h>
#include <linux/input-event-codes.h>
#include <poll.h>
#include <stdlib.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/timerfd.h>
#include <unistd.h>

int64_t wl_now_ns(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000000000LL + t.tv_nsec;
}

int wl_watch(aesy_wl *w, int fd, uint32_t events) {
    struct epoll_event ev = {.events = events, .data.fd = fd};
    return epoll_ctl(w->poll_fd, EPOLL_CTL_ADD, fd, &ev);
}

int wl_flush_requests(aesy_wl *w) {
    bool blocked = wl_display_flush(w->display) < 0;
    if (blocked && errno != EAGAIN) return AESY_WL_E_CLOSED;
    if (blocked != w->blocked) {
        int fd = wl_display_get_fd(w->display);
        struct epoll_event ev = {.events = EPOLLIN | (blocked ? EPOLLOUT : 0), .data.fd = fd};
        if (epoll_ctl(w->poll_fd, EPOLL_CTL_MOD, fd, &ev)) return AESY_WL_E_CLOSED;
        w->blocked = blocked;
    }
    return 0;
}

int wl_ready(aesy_wl *w, int feature) {
    if (!w) return AESY_WL_E_ARG;
    if (!(w->features & feature)) return AESY_WL_E_UNSUPPORTED;
    return w->blocked ? AESY_WL_E_BUSY : 0;
}

int32_t aesy_wl_features(const aesy_wl *w) {
    return w ? w->features : AESY_WL_E_ARG;
}

int32_t aesy_wl_fd(const aesy_wl *w) {
    return w ? w->poll_fd : AESY_WL_E_ARG;
}

int32_t aesy_wl_dispatch(aesy_wl *w) {
    if (!w) return AESY_WL_E_ARG;
    struct epoll_event events[16];
    int n = epoll_wait(w->poll_fd, events, 16, 0);
    if (n < 0 && errno != EINTR) return AESY_WL_E_IO;
    for (int i = 0; i < n; i++) {
        if (events[i].data.fd != wl_display_get_fd(w->display)) continue;
        if (events[i].events & (EPOLLHUP | EPOLLERR)) return AESY_WL_E_CLOSED;
        if (!(events[i].events & EPOLLIN)) continue;
        if (wl_display_prepare_read(w->display) == 0 &&
            wl_display_read_events(w->display) < 0) return AESY_WL_E_CLOSED;
    }
    /* La selección puede haber cambiado en el mismo lote que el EOF del pipe. */
    if (wl_display_dispatch_pending(w->display) < 0) return AESY_WL_E_CLOSED;
    if (w->clip && wl_clip_dispatch(w) < 0) return AESY_WL_E_IO;
    return wl_flush_requests(w);
}

struct globals {
    uint32_t seat, pointer, keyboard, ext, wlr;
    bool done;
};

static void global(void *data, struct wl_registry *, uint32_t name, const char *type, uint32_t) {
    struct globals *g = data;
    if (!strcmp(type, wl_seat_interface.name) && !g->seat) g->seat = name;
    if (!strcmp(type, zwlr_virtual_pointer_manager_v1_interface.name)) g->pointer = name;
    if (!strcmp(type, zwp_virtual_keyboard_manager_v1_interface.name)) g->keyboard = name;
    if (!strcmp(type, ext_data_control_manager_v1_interface.name)) g->ext = name;
    if (!strcmp(type, zwlr_data_control_manager_v1_interface.name)) g->wlr = name;
}

static void removed(void *, struct wl_registry *, uint32_t) {}

static void synced(void *data, struct wl_callback *, uint32_t) {
    ((struct globals *)data)->done = true;
}

static bool discover(aesy_wl *w, struct wl_registry *reg, struct globals *g) {
    static const struct wl_registry_listener registry = {global, removed};
    static const struct wl_callback_listener listener = {synced};
    wl_registry_add_listener(reg, &registry, g);
    struct wl_callback *sync = wl_display_sync(w->display);
    if (!sync) return false;
    wl_callback_add_listener(sync, &listener, g);
    int64_t end = wl_now_ns() + 2000000000;
    struct pollfd p = {w->poll_fd, POLLIN, 0};
    while (aesy_wl_dispatch(w) == 0 && !g->done) {
        int64_t left = end - wl_now_ns();
        if (left <= 0 || (poll(&p, 1, (int)(left / 1000000 + 1)) < 0 && errno != EINTR)) break;
    }
    wl_callback_destroy(sync);
    return g->done;
}

static bool bind_devices(aesy_wl *w, struct wl_registry *reg) {
    struct globals g = {0};
    if (!discover(w, reg, &g)) return false;
    if (g.seat) {
        w->seat = wl_registry_bind(reg, g.seat, &wl_seat_interface, 1);
        if (!w->seat) return false;
    }
    if (g.pointer) {
        struct zwlr_virtual_pointer_manager_v1 *m =
            wl_registry_bind(reg, g.pointer, &zwlr_virtual_pointer_manager_v1_interface, 1);
        if (!m) return false;
        w->pointer = zwlr_virtual_pointer_manager_v1_create_virtual_pointer(m, w->seat);
        zwlr_virtual_pointer_manager_v1_destroy(m);
        if (!w->pointer) return false;
        w->features |= AESY_WL_POINTER;
    }
    if (g.keyboard && w->seat) {
        struct zwp_virtual_keyboard_manager_v1 *m =
            wl_registry_bind(reg, g.keyboard, &zwp_virtual_keyboard_manager_v1_interface, 1);
        if (!m) return false;
        w->keyboard = zwp_virtual_keyboard_manager_v1_create_virtual_keyboard(m, w->seat);
        zwp_virtual_keyboard_manager_v1_destroy(m);
        if (!w->keyboard) return false;
        w->features |= AESY_WL_KEYBOARD;
    }
    if ((g.ext || g.wlr) && w->seat) {
        if (!wl_clip_open(w, g.ext ? g.ext : g.wlr, g.ext != 0, reg)) return false;
        w->features |= AESY_WL_CLIPBOARD;
    }
    return true;
}

// Desde libwayland 1.23. Con una anterior el tope es 4 KiB: si el compositor se atrasa, se corta antes.
__attribute__((weak)) void wl_display_set_max_buffer_size(struct wl_display *display, size_t max_buffer_size);

aesy_wl *aesy_wl_open(int32_t *error) {
    if (error) *error = AESY_WL_E_IO;
    aesy_wl *w = calloc(1, sizeof(*w));
    if (!w) return NULL;
    w->timer = timerfd_create(CLOCK_MONOTONIC, TFD_NONBLOCK | TFD_CLOEXEC);
    w->poll_fd = epoll_create1(EPOLL_CLOEXEC);
    if (w->timer < 0 || w->poll_fd < 0 || wl_watch(w, w->timer, EPOLLIN)) goto fail;
    w->display = wl_display_connect(NULL);
    if (!w->display || wl_watch(w, wl_display_get_fd(w->display), EPOLLIN)) goto fail;
    if (wl_display_set_max_buffer_size) wl_display_set_max_buffer_size(w->display, 512 * 1024);
    struct wl_registry *reg = wl_display_get_registry(w->display);
    if (!reg) goto fail;
    bool ok = bind_devices(w, reg);
    wl_registry_destroy(reg);
    if (!ok || wl_flush_requests(w) < 0) goto fail;
    if (error) *error = 0;
    return w;
fail:
    aesy_wl_close(w);
    return NULL;
}

void aesy_wl_close(aesy_wl *w) {
    if (!w) return;
    if (w->clip) wl_clip_close(w);
    if (w->keyboard) zwp_virtual_keyboard_v1_destroy(w->keyboard);
    if (w->pointer) zwlr_virtual_pointer_v1_destroy(w->pointer);
    if (w->seat) wl_seat_destroy(w->seat);
    if (w->display) wl_display_disconnect(w->display);
    if (w->timer >= 0) close(w->timer);
    if (w->poll_fd >= 0) close(w->poll_fd);
    free(w);
}

static bool fits_fixed(double d) {
    return d >= INT32_MIN / 256.0 && d <= INT32_MAX / 256.0;
}

int32_t aesy_wl_move(aesy_wl *w, double dx, double dy) {
    int rc = wl_ready(w, AESY_WL_POINTER);
    if (rc) return rc;
    if (!fits_fixed(dx) || !fits_fixed(dy)) return AESY_WL_E_ARG;
    zwlr_virtual_pointer_v1_motion(w->pointer, (uint32_t)(wl_now_ns() / 1000000),
                                   wl_fixed_from_double(dx), wl_fixed_from_double(dy));
    zwlr_virtual_pointer_v1_frame(w->pointer);
    return wl_flush_requests(w);
}

int32_t aesy_wl_scroll(aesy_wl *w, double dx, double dy) {
    int rc = wl_ready(w, AESY_WL_POINTER);
    if (rc) return rc;
    if (!fits_fixed(dx) || !fits_fixed(dy)) return AESY_WL_E_ARG;
    uint32_t t = (uint32_t)(wl_now_ns() / 1000000);
    if (dx != 0) zwlr_virtual_pointer_v1_axis(w->pointer, t, WL_POINTER_AXIS_HORIZONTAL_SCROLL,
                                         wl_fixed_from_double(dx));
    if (dy != 0) zwlr_virtual_pointer_v1_axis(w->pointer, t, WL_POINTER_AXIS_VERTICAL_SCROLL,
                                         wl_fixed_from_double(dy));
    zwlr_virtual_pointer_v1_frame(w->pointer);
    return wl_flush_requests(w);
}

int32_t aesy_wl_button(aesy_wl *w, uint32_t code, int32_t down) {
    int rc = wl_ready(w, AESY_WL_POINTER);
    if (rc) return rc;
    if (code < BTN_MOUSE || code > BTN_TASK || (down != 0 && down != 1)) return AESY_WL_E_ARG;
    zwlr_virtual_pointer_v1_button(w->pointer, (uint32_t)(wl_now_ns() / 1000000), code, (uint32_t)down);
    zwlr_virtual_pointer_v1_frame(w->pointer);
    return wl_flush_requests(w);
}
