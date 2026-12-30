#define _GNU_SOURCE
#include "aesy_drop.h"
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/eventfd.h>
#include <sys/timerfd.h>
#include <unistd.h>
#include <wayland-client-protocol.h>
#include <wayland-client.h>

enum { DEVICE_MAX = 4, OFFER_MAX = 64, MIME_MAX = 128, DATA_MAX = 1048576 };
typedef int (*add_fn)(struct wl_proxy *, void (**)(void), void *);
typedef void (*disconnect_fn)(struct wl_display *);
static add_fn original_add;
static disconnect_fn original_disconnect;
static int epfd = -1, wake_fd = -1, timer_fd = -1, read_fd = -1;
static bool initialized, hover, have_data, overflow;
static uint8_t buffer[DATA_MAX];
static size_t length;
typedef struct device device;
typedef struct offer {
    struct wl_data_offer *proxy;
    device *owner;
    const struct wl_data_offer_listener *ui;
    void *ui_data;
    char *mimes[MIME_MAX];
    size_t mime_count;
    bool uri, ui_owned, accepted, action_accepted;
} offer;
struct device {
    struct wl_data_device *proxy;
    const struct wl_data_device_listener *ui;
    void *ui_data;
    offer *current;
    bool used;
    struct wl_display *display;
};
static device devices[DEVICE_MAX];
static offer offers[OFFER_MAX];
static offer *reading;
static size_t read_length;

static bool initialize(void) {
    if (initialized)
        return epfd >= 0;
    initialized = true;
    epfd = epoll_create1(EPOLL_CLOEXEC);
    if (epfd < 0)
        return false;
    wake_fd = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
    timer_fd = timerfd_create(CLOCK_MONOTONIC, TFD_CLOEXEC | TFD_NONBLOCK);
    if (wake_fd < 0 || timer_fd < 0)
        goto fail;
    struct epoll_event ev = {.events = EPOLLIN, .data.fd = wake_fd};
    if (epoll_ctl(epfd, EPOLL_CTL_ADD, wake_fd, &ev) < 0)
        goto fail;
    ev.data.fd = timer_fd;
    if (epoll_ctl(epfd, EPOLL_CTL_ADD, timer_fd, &ev) < 0)
        goto fail;
    return true;
fail:
    if (wake_fd >= 0)
        close(wake_fd);
    if (timer_fd >= 0)
        close(timer_fd);
    close(epfd);
    epfd = wake_fd = timer_fd = -1;
    return false;
}
static void changed(void) {
    uint64_t one = 1;
    if (wake_fd >= 0)
        (void)write(wake_fd, &one, sizeof(one));
}
static device *device_for(struct wl_proxy *p) {
    for (size_t i = 0; i < DEVICE_MAX; ++i)
        if (devices[i].used && (struct wl_proxy *)devices[i].proxy == p)
            return &devices[i];
    return NULL;
}
static offer *offer_for(struct wl_proxy *p) {
    for (size_t i = 0; i < OFFER_MAX; ++i)
        if (offers[i].proxy && (struct wl_proxy *)offers[i].proxy == p)
            return &offers[i];
    return NULL;
}
static offer *offer_new(struct wl_data_offer *p, device *d) {
    for (size_t i = 0; i < OFFER_MAX; ++i)
        if (!offers[i].proxy) {
            memset(&offers[i], 0, sizeof(offers[i]));
            offers[i].proxy = p;
            offers[i].owner = d;
            return &offers[i];
        }
    return NULL;
}
static void offer_clear(offer *o) {
    if (!o)
        return;
    for (size_t i = 0; i < o->mime_count; ++i)
        free(o->mimes[i]);
    if (o->owner && o->owner->current == o)
        o->owner->current = NULL;
    memset(o, 0, sizeof(*o));
}
static void read_end(bool success) {
    offer *o = reading;
    if (!o)
        return;
    struct itimerspec disarm = {0};
    (void)timerfd_settime(timer_fd, 0, &disarm, NULL);
    if (read_fd >= 0) {
        (void)epoll_ctl(epfd, EPOLL_CTL_DEL, read_fd, NULL);
        close(read_fd);
    }
    read_fd = -1;
    reading = NULL;
    if (success && !overflow) {
        length = read_length;
        have_data = true;
    } else {
        length = 0;
        have_data = false;
    }
    if (success && o->accepted && o->action_accepted &&
        wl_proxy_get_version((struct wl_proxy *)o->proxy) >= 3)
        wl_data_offer_finish(o->proxy);
    wl_data_offer_destroy(o->proxy);
    offer_clear(o);
    changed();
}
static void offer_mime(void *data, struct wl_data_offer *p, const char *mime) {
    offer *o = data;
    if (!o || !mime)
        return;
    if (!strcmp(mime, "text/uri-list"))
        o->uri = true;
    if (o->mime_count < MIME_MAX) {
        char *s = strdup(mime);
        if (s)
            o->mimes[o->mime_count++] = s;
    }
    if (o->ui_owned && o->ui && o->ui->offer)
        o->ui->offer(o->ui_data, p, mime);
}
static void offer_actions(void *data, struct wl_data_offer *p, uint32_t actions) {
    offer *o = data;
    if (o && o->ui_owned && o->ui && o->ui->source_actions)
        o->ui->source_actions(o->ui_data, p, actions);
}
static void offer_action(void *data, struct wl_data_offer *p, uint32_t action) {
    offer *o = data;
    if (o && action == WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY)
        o->action_accepted = true;
    if (o && o->ui_owned && o->ui && o->ui->action)
        o->ui->action(o->ui_data, p, action);
}
static const struct wl_data_offer_listener shim_offer = {offer_mime, offer_actions, offer_action};
static void device_offer(void *data, struct wl_data_device *p, struct wl_data_offer *id) {
    device *d = data;
    offer *o = offer_new(id, d);
    (void)p;
    if (o)
        (void)original_add((struct wl_proxy *)id, (void (**)(void))&shim_offer, o);
}
static void pass_selection_offer(device *d, struct wl_data_offer *id) {
    if (d->ui && d->ui->data_offer)
        d->ui->data_offer(d->ui_data, d->proxy, id);
    offer *o = offer_for((struct wl_proxy *)id);
    if (o)
        o->ui_owned = true;
}
static void device_enter(void *data, struct wl_data_device *p, uint32_t serial,
                         struct wl_surface *surface, wl_fixed_t x, wl_fixed_t y,
                         struct wl_data_offer *id) {
    device *d = data;
    offer *o = offer_for((struct wl_proxy *)id);
    (void)p;
    (void)surface;
    (void)x;
    (void)y;
    d->current = o;
    hover = o && o->uri;
    if (o) {
        if (o->uri) {
            wl_data_offer_accept(id, serial, "text/uri-list");
            o->accepted = true;
        } else
            wl_data_offer_accept(id, serial, NULL);
        if (wl_proxy_get_version((struct wl_proxy *)id) >= 3) {
            uint32_t action = o->uri ? WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY
                                     : WL_DATA_DEVICE_MANAGER_DND_ACTION_NONE;
            wl_data_offer_set_actions(id, action, action);
        }
    }
    changed();
}
static void device_leave(void *data, struct wl_data_device *p) {
    device *d = data;
    (void)p;
    if (!reading || reading->owner != d) {
        hover = false;
        if (d->current && !d->current->ui_owned) {
            wl_data_offer_destroy(d->current->proxy);
            offer_clear(d->current);
        }
    }
    changed();
}
static void device_motion(void *data, struct wl_data_device *p, uint32_t t, wl_fixed_t x,
                          wl_fixed_t y) {
    (void)data;
    (void)p;
    (void)t;
    (void)x;
    (void)y;
}
static void device_drop(void *data, struct wl_data_device *p) {
    device *d = data;
    offer *o = d->current;
    (void)p;
    hover = false;
    if (!o || !o->uri) {
        changed();
        return;
    }
    if (reading)
        read_end(false);
    int fds[2];
    if (pipe2(fds, O_CLOEXEC | O_NONBLOCK) < 0) {
        wl_data_offer_destroy(o->proxy);
        offer_clear(o);
        changed();
        return;
    }
    reading = o;
    read_fd = fds[0];
    read_length = 0;
    overflow = false;
    wl_data_offer_receive(o->proxy, "text/uri-list", fds[1]);
    close(fds[1]);
    struct itimerspec deadline = {.it_value = {.tv_sec = 2}};
    (void)timerfd_settime(timer_fd, 0, &deadline, NULL);
    struct epoll_event ev = {.events = EPOLLIN | EPOLLHUP | EPOLLERR, .data.fd = read_fd};
    if (epoll_ctl(epfd, EPOLL_CTL_ADD, read_fd, &ev) < 0)
        read_end(false);
    changed();
}
static void device_selection(void *data, struct wl_data_device *p, struct wl_data_offer *id) {
    device *d = data;
    (void)p;
    if (id)
        pass_selection_offer(d, id);
    if (d->ui && d->ui->selection)
        d->ui->selection(d->ui_data, d->proxy, id);
    if (id)
        offer_clear(offer_for((struct wl_proxy *)id));
}
static const struct wl_data_device_listener shim_device = {
    device_offer, device_enter, device_leave, device_motion, device_drop, device_selection};

static void forget_read(void);
// Desde libwayland 1.23. Sin ella no se distinguen las conexiones, y la ventana tiene una sola.
__attribute__((weak)) struct wl_display *wl_proxy_get_display(struct wl_proxy *proxy);
int wl_proxy_add_listener(struct wl_proxy *proxy, void (**implementation)(void), void *data) {
    if (!original_add)
        original_add = (add_fn)dlsym(RTLD_NEXT, "wl_proxy_add_listener");
    if (!original_add)
        return -1;
    const char *cls = wl_proxy_get_class(proxy);
    if (cls && !strcmp(cls, "wl_data_device")) {
        device *d = device_for(proxy);
        struct wl_display *display = wl_proxy_get_display ? wl_proxy_get_display(proxy) : NULL;
        if (!d) {
            for (size_t i = 0; i < DEVICE_MAX; ++i) {
                if (devices[i].used && devices[i].display == display) {
                    device *old = &devices[i];
                    if (reading && reading->owner == old)
                        forget_read();
                    for (size_t j = 0; j < OFFER_MAX; ++j) {
                        if (offers[j].proxy && offers[j].owner == old)
                            offer_clear(&offers[j]);
                    }
                    memset(old, 0, sizeof(*old));
                    hover = false;
                    changed();
                    d = old;
                    break;
                }
            }
        }
        if (!d) {
            for (size_t i = 0; i < DEVICE_MAX; ++i) {
                if (!devices[i].used) {
                    d = &devices[i];
                    break;
                }
            }
        }
        if (d) {
            memset(d, 0, sizeof(*d));
            d->used = true;
            d->proxy = (struct wl_data_device *)proxy;
            d->display = display;
            d->ui = (const struct wl_data_device_listener *)implementation;
            d->ui_data = data;
            (void)initialize();
            return original_add(proxy, (void (**)(void))&shim_device, d);
        }
    }
    if (cls && !strcmp(cls, "wl_data_offer")) {
        offer *o = offer_for(proxy);
        if (o) {
            o->ui = (const struct wl_data_offer_listener *)implementation;
            o->ui_data = data;
            for (size_t i = 0; i < o->mime_count; ++i)
                if (o->ui && o->ui->offer)
                    o->ui->offer(data, (struct wl_data_offer *)proxy, o->mimes[i]);
            return 0;
        }
    }
    return original_add(proxy, implementation, data);
}
static void forget_read(void) {
    if (!reading)
        return;
    struct itimerspec disarm = {0};
    (void)timerfd_settime(timer_fd, 0, &disarm, NULL);
    if (read_fd >= 0) {
        (void)epoll_ctl(epfd, EPOLL_CTL_DEL, read_fd, NULL);
        close(read_fd);
    }
    read_fd = -1;
    reading = NULL;
    read_length = 0;
    overflow = false;
}
static void forget_display(struct wl_display *display) {
    bool forgot = false;
    if (reading && reading->owner && reading->owner->display == display)
        forget_read();
    for (size_t i = 0; i < OFFER_MAX; ++i) {
        offer *o = &offers[i];
        if (o->proxy && o->owner && o->owner->display == display) {
            offer_clear(o);
            forgot = true;
        }
    }
    for (size_t i = 0; i < DEVICE_MAX; ++i) {
        device *d = &devices[i];
        if (d->used && d->display == display) {
            memset(d, 0, sizeof(*d));
            forgot = true;
        }
    }
    if (forgot) {
        hover = false;
        changed();
    }
}
void wl_display_disconnect(struct wl_display *display) {
    if (!original_disconnect)
        original_disconnect = (disconnect_fn)dlsym(RTLD_NEXT, "wl_display_disconnect");
    forget_display(wl_proxy_get_display ? display : NULL);
    if (original_disconnect)
        original_disconnect(display);
}
int32_t aesy_drop_fd(void) {
    return initialize() ? epfd : -1;
}
int32_t aesy_drop_dispatch(void) {
    if (!initialize())
        return -1;
    struct epoll_event ev[8];
    int n = epoll_wait(epfd, ev, 8, 0);
    if (n < 0 && errno != EINTR)
        return -1;
    bool did = false;
    for (int i = 0; i < n; ++i) {
        if (ev[i].data.fd == wake_fd) {
            uint64_t v;
            while (read(wake_fd, &v, sizeof(v)) > 0) {
            }
            did = true;
        } else if (ev[i].data.fd == timer_fd) {
            uint64_t v;
            (void)read(timer_fd, &v, sizeof(v));
            if (reading)
                read_end(false);
            did = true;
        } else if (ev[i].data.fd == read_fd && reading) {
            for (;;) {
                uint8_t chunk[8192];
                ssize_t got = read(read_fd, chunk, sizeof(chunk));
                if (got > 0) {
                    if ((size_t)got > DATA_MAX - read_length) {
                        overflow = true;
                        read_end(false);
                        did = true;
                        break;
                    }
                    memcpy(buffer + read_length, chunk, (size_t)got);
                    read_length += (size_t)got;
                } else if (!got) {
                    read_end(!overflow);
                    did = true;
                    break;
                } else if (errno == EINTR)
                    continue;
                else if (errno != EAGAIN && errno != EWOULDBLOCK) {
                    read_end(false);
                    did = true;
                    break;
                } else
                    break;
            }
        }
    }
    return did ? 1 : 0;
}
int32_t aesy_drop_hover(void) {
    return hover ? 1 : 0;
}
int64_t aesy_drop_take(uint8_t *out, size_t cap) {
    if (!have_data || (!out && cap))
        return 0;
    if (cap < length)
        return -1;
    if (length)
        memcpy(out, buffer, length);
    int64_t n = (int64_t)length;
    have_data = false;
    length = 0;
    return n;
}
