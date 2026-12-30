#define _GNU_SOURCE
#include "internal.h"
#include "generated/ext-data-control-v1-client.h"
#include "generated/wlr-data-control-unstable-v1-client.h"
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/random.h>
#include <sys/stat.h>
#include <sys/timerfd.h>
#include <unistd.h>

#define HINT "x-kde-passwordManagerHint"
static const char *const formats[] = {
    "text/plain;charset=utf-8", "text/plain;charset=UTF-8", "text/plain; charset=utf-8",
    "text/plain; charset=UTF-8", "UTF8_STRING", "text/plain"
};
enum { FORMATS = sizeof(formats) / sizeof(*formats), WRITERS = 4 };

struct transfer {
    int fd;
    int64_t deadline;
    size_t pos;
};

struct offer {
    void *proxy;
    unsigned format;
    bool hint, own;
};

struct clipboard {
    aesy_wl *w;
    bool ext;
    void *manager, *device, *source;
    struct offer pending, current;
    struct transfer input, output[WRITERS];
    uint8_t *in, *out;
    size_t ready, len;
    char marker[64];
};

/* Las solicitudes de v1 coinciden, pero cada constructor necesita la interfaz de su familia. */
#define REQUEST(c, method, ...) ((c)->ext ? ext_data_control_##method(__VA_ARGS__) : \
                                             zwlr_data_control_##method(__VA_ARGS__))

static bool valid(const uint8_t *s, size_t len) {
    if (!len) return true;
    if (!s) return false;
    const uint8_t *end = s + len;
    while (s < end) if (!wl_decode(&s, end)) return false;
    return true;
}

static unsigned format(const char *mime) {
    for (unsigned i = 0; i < FORMATS; i++) if (!strcmp(mime, formats[i])) return i;
    return FORMATS;
}

static void stop(struct clipboard *c, struct transfer *t) {
    if (t->fd < 0) return;
    epoll_ctl(c->w->poll_fd, EPOLL_CTL_DEL, t->fd, NULL);
    close(t->fd);
    t->fd = -1;
}

static bool start(struct clipboard *c, struct transfer *t, int fd, uint32_t events) {
    int flags = fcntl(fd, F_GETFL);
    if (flags < 0 || fcntl(fd, F_SETFL, flags | O_NONBLOCK) < 0 || wl_watch(c->w, fd, events)) {
        close(fd);
        return false;
    }
    *t = (struct transfer){fd, wl_now_ns() + 2000000000, 0};
    return true;
}

static void discard(struct clipboard *c, struct offer *o) {
    if (o->proxy) REQUEST(c, offer_v1_destroy, o->proxy);
    *o = (struct offer){.format = FORMATS};
}

static void cancel_read(struct clipboard *c) {
    stop(c, &c->input);
    discard(c, &c->current);
    c->ready = 0;
}

static void receive(struct clipboard *c) {
    struct offer *o = &c->current;
    int fds[2];
    if (o->own || o->format == FORMATS || pipe2(fds, O_CLOEXEC)) {
        discard(c, o);
        return;
    }
    /* Solo el extremo local es no bloqueante. El emisor puede usar write sin reintentos. */
    if (start(c, &c->input, fds[0], EPOLLIN))
        REQUEST(c, offer_v1_receive, o->proxy, o->hint ? HINT : formats[o->format], fds[1]);
    else discard(c, o);
    close(fds[1]);
}

static void read_clip(struct clipboard *c) {
    struct transfer *t = &c->input;
    if (t->fd < 0) return;
    if (wl_now_ns() >= t->deadline) {
        cancel_read(c);
        return;
    }
    size_t max = c->current.hint ? 64 : AESY_WL_CLIP_MAX;
    uint8_t extra;
    ssize_t n = t->pos < max ? read(t->fd, c->in + t->pos, max - t->pos) : read(t->fd, &extra, 1);
    if (n < 0 && (errno == EAGAIN || errno == EINTR)) return;
    if (n < 0 || (n && t->pos == max)) {
        cancel_read(c);
    } else if (n) {
        t->pos += (size_t)n;
    } else {
        stop(c, t);
        if (c->current.hint) {
            /* EN-3: jamás pedir el texto en paralelo con el indicador de secreto. */
            if (!t->pos || !memcmp(c->in, "secret", t->pos < 6 ? t->pos : 6)) {
                cancel_read(c);
                return;
            }
            c->current.hint = false;
            receive(c);
        } else {
            if (valid(c->in, t->pos)) c->ready = t->pos;
            discard(c, &c->current);
        }
    }
}

static void drop_source(struct clipboard *c) {
    for (unsigned i = 0; i < WRITERS; i++) stop(c, &c->output[i]);
    if (c->source) REQUEST(c, source_v1_destroy, c->source);
    c->source = NULL;
    free(c->out);
    c->out = NULL;
    c->len = 0;
}

static void send_clip(struct clipboard *c, const char *mime, int fd) {
    struct stat st;
    if (c->len && format(mime) != FORMATS && !fstat(fd, &st) && S_ISFIFO(st.st_mode)) {
        for (unsigned i = 0; i < WRITERS; i++) {
            if (c->output[i].fd < 0) {
                start(c, &c->output[i], fd, EPOLLOUT);
                return;
            }
        }
    }
    close(fd);
}

/* Evita cambiar SIGPIPE para el daemon. Solo consumir una señal generada por este write. */
static ssize_t pipe_write(int fd, const void *p, size_t len) {
    sigset_t set, old, pending;
    sigemptyset(&set);
    sigaddset(&set, SIGPIPE);
    if (pthread_sigmask(SIG_BLOCK, &set, &old)) {
        errno = EIO;
        return -1;
    }
    sigpending(&pending);
    ssize_t n = write(fd, p, len);
    int saved = errno;
    /* Si el lector cierra tras leer una parte, Linux puede devolver bytes y señalar a la vez. */
    if (((n < 0 && saved == EPIPE) || (n >= 0 && (size_t)n < len)) &&
        !sigismember(&pending, SIGPIPE)) {
        struct timespec zero = {0};
        while (sigtimedwait(&set, NULL, &zero) < 0 && errno == EINTR) {}
    }
    pthread_sigmask(SIG_SETMASK, &old, NULL);
    errno = saved;
    return n;
}

int wl_clip_dispatch(aesy_wl *w) {
    struct clipboard *c = w->clip;
    read_clip(c);
    int64_t next = c->input.fd < 0 ? 0 : c->input.deadline;
    for (unsigned i = 0; i < WRITERS; i++) {
        struct transfer *t = &c->output[i];
        if (t->fd < 0) continue;
        if (wl_now_ns() >= t->deadline) {
            stop(c, t);
            continue;
        }
        ssize_t n = pipe_write(t->fd, c->out + t->pos, c->len - t->pos);
        if (n > 0) t->pos += (size_t)n;
        if (t->pos == c->len || (n < 0 && errno != EAGAIN && errno != EINTR)) stop(c, t);
        else if (!next || next > t->deadline) next = t->deadline;
    }
    struct itimerspec timeout = {.it_value = {next / 1000000000, next % 1000000000}};
    return timerfd_settime(w->timer, TFD_TIMER_ABSTIME, &timeout, NULL);
}

/* ext y wlr comparten nombres y argumentos de eventos. libwayland resuelve los new_id
 * entrantes a proxies antes de llamar al dispatcher. */
static int event(const void *, void *target, uint32_t, const struct wl_message *msg,
                 union wl_argument *a) {
    struct clipboard *c = wl_proxy_get_user_data(target);
    const char *name = msg->name;
    if (!strcmp(name, "data_offer")) {
        discard(c, &c->pending);
        c->pending.proxy = a[0].o;
        wl_proxy_add_dispatcher(c->pending.proxy, event, NULL, c);
    } else if (!strcmp(name, "offer") && target == c->pending.proxy) {
        unsigned f = format(a[0].s);
        if (f < c->pending.format) c->pending.format = f;
        if (!strcmp(a[0].s, HINT)) c->pending.hint = true;
        if (!strcmp(a[0].s, c->marker)) c->pending.own = true;
    } else if (!strcmp(name, "primary_selection")) {
        if (a[0].o == c->pending.proxy) discard(c, &c->pending);
    } else if (!strcmp(name, "selection")) {
        cancel_read(c);
        if (a[0].o && a[0].o == c->pending.proxy) {
            c->current = c->pending;
            c->pending = (struct offer){.format = FORMATS};
            receive(c);
        }
    } else if (!strcmp(name, "send")) {
        send_clip(c, a[0].s, a[1].h);
    } else if (!strcmp(name, "cancelled")) {
        drop_source(c);
    } else if (!strcmp(name, "finished")) {
        cancel_read(c);
        discard(c, &c->pending);
        drop_source(c);
        REQUEST(c, device_v1_destroy, c->device);
        c->device = NULL;
        c->w->features &= ~AESY_WL_CLIPBOARD;
    }
    return 0;
}

bool wl_clip_open(aesy_wl *w, uint32_t name, bool ext, struct wl_registry *reg) {
    struct clipboard *c = calloc(1, sizeof(*c));
    if (!c) return false;
    w->clip = c;
    c->w = w;
    c->ext = ext;
    c->input.fd = -1;
    for (unsigned i = 0; i < WRITERS; i++) c->output[i].fd = -1;
    c->in = malloc(AESY_WL_CLIP_MAX);
    unsigned long long id;
    if (!c->in || getrandom(&id, sizeof(id), GRND_NONBLOCK) != sizeof(id)) return false;
    snprintf(c->marker, sizeof(c->marker), "application/x-aesy-%016llx", id);
    c->manager = wl_registry_bind(reg, name, ext ? &ext_data_control_manager_v1_interface :
                                                   &zwlr_data_control_manager_v1_interface, 1);
    if (!c->manager) return false;
    c->device = ext ? (void *)ext_data_control_manager_v1_get_data_device(c->manager, w->seat) :
                      (void *)zwlr_data_control_manager_v1_get_data_device(c->manager, w->seat);
    return c->device && !wl_proxy_add_dispatcher(c->device, event, NULL, c);
}

void wl_clip_close(aesy_wl *w) {
    struct clipboard *c = w->clip;
    cancel_read(c);
    discard(c, &c->pending);
    drop_source(c);
    if (c->device) REQUEST(c, device_v1_destroy, c->device);
    if (c->manager) REQUEST(c, manager_v1_destroy, c->manager);
    free(c->in);
    free(c);
}

int64_t aesy_wl_clipboard(aesy_wl *w, uint8_t *out, size_t cap) {
    if (!w || (!out && cap)) return AESY_WL_E_ARG;
    if (!(w->features & AESY_WL_CLIPBOARD)) return AESY_WL_E_UNSUPPORTED;
    struct clipboard *c = w->clip;
    size_t n = c->ready;
    if (n > cap) return AESY_WL_E_SPACE;
    if (n) memcpy(out, c->in, n);
    c->ready = 0;
    return (int64_t)n;
}

int32_t aesy_wl_set_clipboard(aesy_wl *w, const uint8_t *s, size_t len) {
    int rc = wl_ready(w, AESY_WL_CLIPBOARD);
    if (rc) return rc;
    if (len > AESY_WL_CLIP_MAX || !valid(s, len)) return AESY_WL_E_ARG;
    struct clipboard *c = w->clip;
    uint8_t *copy = malloc(len ? len : 1);
    if (!copy) return AESY_WL_E_IO;
    if (len) memcpy(copy, s, len);
    void *source = c->ext ? (void *)ext_data_control_manager_v1_create_data_source(c->manager) :
                           (void *)zwlr_data_control_manager_v1_create_data_source(c->manager);
    if (!source || wl_proxy_add_dispatcher(source, event, NULL, c)) {
        if (source) REQUEST(c, source_v1_destroy, source);
        free(copy);
        return AESY_WL_E_IO;
    }
    drop_source(c);
    cancel_read(c);
    c->source = source;
    c->out = copy;
    c->len = len;
    for (unsigned i = 0; i < FORMATS; i++) REQUEST(c, source_v1_offer, source, formats[i]);
    REQUEST(c, source_v1_offer, source, c->marker);
    REQUEST(c, device_v1_set_selection, c->device, source);
    return wl_flush_requests(w);
}
