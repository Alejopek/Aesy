#ifndef AESY_WL_INTERNAL_H
#define AESY_WL_INTERNAL_H

#include "aesy_wayland.h"
#include <wayland-client.h>

struct aesy_wl {
    struct wl_display *display;
    struct wl_seat *seat;
    struct zwlr_virtual_pointer_v1 *pointer;
    struct zwp_virtual_keyboard_v1 *keyboard;
    struct clipboard *clip;
    int poll_fd, timer;
    int32_t features;
    bool blocked, mapped;
    uint8_t ascii[128];
    uint32_t masks[4];
};

#pragma GCC visibility push(hidden)
int64_t wl_now_ns(void);
int wl_watch(aesy_wl *w, int fd, uint32_t events);
int wl_flush_requests(aesy_wl *w);
int wl_ready(aesy_wl *w, int feature);
uint32_t wl_decode(const uint8_t **cursor, const uint8_t *end);
bool wl_clip_open(aesy_wl *w, uint32_t name, bool ext, struct wl_registry *reg);
void wl_clip_close(aesy_wl *w);
int wl_clip_dispatch(aesy_wl *w);
#pragma GCC visibility pop

#endif
