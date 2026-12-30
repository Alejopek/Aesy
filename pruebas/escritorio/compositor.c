#define _GNU_SOURCE
#include "ext-data-control-v1-server.h"
#include "virtual-keyboard-unstable-v1-server.h"
#include "wlr-virtual-pointer-unstable-v1-server.h"
#include <errno.h>
#include <fcntl.h>
#include <linux/input-event-codes.h>
#include <poll.h>
#include <signal.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>
#include <wayland-server.h>
#include <xkbcommon/xkbcommon.h>

#define MIME "text/plain;charset=utf-8"
#define HINT "x-kde-passwordManagerHint"
#define CLIP_MAX 1048576

struct pending_write {
    int fd;
    char *data;
    size_t len;
    size_t pos;
};

struct pending_read {
    int fd;
    char *data;
    size_t len;
    size_t cap;
};

static struct {
    struct wl_display *display;
    struct wl_resource *seat;
    struct wl_resource *device;
    struct wl_resource *source;
    struct xkb_context *xkb;
    struct xkb_state *state;
    uint32_t mods;
    double pending_ax_x;
    double pending_ax_y;
    bool has_ax_x;
    bool has_ax_y;
    char *offer_text;
    bool offer_secret;
    struct pending_write writes[16];
    size_t nwrites;
    struct pending_read reads[8];
    size_t nreads;
    char inbuf[524288];
    size_t inlen;
    bool stop;
} g;

static void on_term(int sig) {
    (void)sig;
    g.stop = true;
}

static void queue_write(int fd, const char *text) {
    if (g.nwrites >= 16) {
        close(fd);
        return;
    }
    size_t len = strlen(text);
    char *copy = malloc(len + 1);
    if (!copy) {
        close(fd);
        return;
    }
    memcpy(copy, text, len);
    copy[len] = 0;
    fcntl(fd, F_SETFL, O_NONBLOCK);
    g.writes[g.nwrites++] = (struct pending_write){fd, copy, len, 0};
}

static void queue_read(int fd) {
    if (g.nreads >= 8) {
        close(fd);
        return;
    }
    char *buf = malloc(4096);
    if (!buf) {
        close(fd);
        return;
    }
    fcntl(fd, F_SETFL, O_NONBLOCK);
    g.reads[g.nreads++] = (struct pending_read){fd, buf, 0, 4096};
}

static void map_received(int fd, uint32_t size) {
    if (size == 0 || size > 4 * 1024 * 1024) {
        close(fd);
        return;
    }
    char *s = mmap(NULL, size, PROT_READ, MAP_PRIVATE, fd, 0);
    if (s != MAP_FAILED) {
        struct xkb_keymap *map = xkb_keymap_new_from_string(
            g.xkb, s, XKB_KEYMAP_FORMAT_TEXT_V1, XKB_KEYMAP_COMPILE_NO_FLAGS);
        if (map) {
            xkb_state_unref(g.state);
            g.state = xkb_state_new(map);
            xkb_keymap_unref(map);
        }
        munmap(s, size);
    }
    close(fd);
}

static void key_received(uint32_t code, uint32_t state) {
    if (!g.state || state != WL_KEYBOARD_KEY_STATE_PRESSED) return;
    xkb_keysym_t sym = xkb_state_key_get_one_sym(g.state, code + 8);
    char name[64];
    name[0] = 0;
    xkb_keysym_get_name(sym, name, sizeof(name));

    char utf8[32];
    int n = xkb_state_key_get_utf8(g.state, code + 8, utf8, sizeof(utf8));
    if (g.mods != 0 || code == KEY_ENTER || code == KEY_BACKSPACE || code == KEY_TAB ||
        code == KEY_ESC || code == KEY_LEFT || code == KEY_RIGHT || code == KEY_UP ||
        code == KEY_DOWN || code == KEY_HOME || code == KEY_END || code == KEY_DELETE ||
        code == KEY_PAGEUP || code == KEY_PAGEDOWN || (code >= KEY_F1 && code <= KEY_F12)) {
        printf("key %u %s mods=%u\n", code, name, g.mods);
        fflush(stdout);
    } else if (n > 0) {
        utf8[n] = 0;
        printf("text %s\n", utf8);
        fflush(stdout);
    } else if (name[0]) {
        printf("key %u %s mods=%u\n", code, name, g.mods);
        fflush(stdout);
    }
}

static int on_request(const void *impl, void *target, uint32_t opcode,
                      const struct wl_message *msg, union wl_argument *a);

static struct wl_resource *make_resource(struct wl_client *client,
                                         const struct wl_interface *iface,
                                         uint32_t id) {
    struct wl_resource *r = wl_resource_create(client, iface, 1, id);
    if (!r) return NULL;
    wl_resource_set_dispatcher(r, on_request, NULL, NULL, NULL);
    return r;
}

static void on_bind(struct wl_client *client, void *data, uint32_t version, uint32_t id) {
    (void)version;
    const struct wl_interface *iface = data;
    struct wl_resource *r = make_resource(client, iface, id);
    if (!r) return;
    if (iface == &wl_seat_interface) {
        g.seat = r;
        wl_seat_send_capabilities(r, WL_SEAT_CAPABILITY_POINTER | WL_SEAT_CAPABILITY_KEYBOARD);
    }
}

static void request_client_clipboard(struct wl_resource *source) {
    int p[2];
    if (pipe2(p, O_CLOEXEC) != 0) return;
    ext_data_control_source_v1_send_send(source, MIME, p[1]);
    close(p[1]);
    wl_display_flush_clients(g.display);
    queue_read(p[0]);
}

static int on_request(const void *impl, void *target, uint32_t opcode,
                      const struct wl_message *msg, union wl_argument *a) {
    (void)impl;
    (void)opcode;
    struct wl_resource *r = target;
    struct wl_client *client = wl_resource_get_client(r);
    const char *name = msg->name;

    if (!strcmp(name, "destroy")) {
        if (r == g.source) g.source = NULL;
        if (r == g.device) g.device = NULL;
        if (r == g.seat) g.seat = NULL;
        wl_resource_destroy(r);
    } else if (!strcmp(name, "create_virtual_pointer")) {
        make_resource(client, &zwlr_virtual_pointer_v1_interface, a[1].n);
    } else if (!strcmp(name, "motion")) {
        printf("motion %.4g %.4g\n", wl_fixed_to_double(a[1].f), wl_fixed_to_double(a[2].f));
        fflush(stdout);
    } else if (!strcmp(name, "axis")) {
        double val = wl_fixed_to_double(a[2].f);
        if (a[1].u == WL_POINTER_AXIS_HORIZONTAL_SCROLL) {
            g.pending_ax_x = val;
            g.has_ax_x = true;
        } else {
            g.pending_ax_y = val;
            g.has_ax_y = true;
        }
    } else if (!strcmp(name, "button")) {
        printf("button %u %u\n", a[1].u, a[2].u);
        fflush(stdout);
    } else if (!strcmp(name, "frame")) {
        if (g.has_ax_x || g.has_ax_y) {
            printf("axis %.4g %.4g\n", g.has_ax_x ? g.pending_ax_x : 0.0,
                   g.has_ax_y ? g.pending_ax_y : 0.0);
            fflush(stdout);
            g.has_ax_x = false;
            g.has_ax_y = false;
        }
    } else if (!strcmp(name, "create_virtual_keyboard")) {
        make_resource(client, &zwp_virtual_keyboard_v1_interface, a[1].n);
    } else if (!strcmp(name, "keymap")) {
        map_received(a[1].h, a[2].u);
    } else if (!strcmp(name, "modifiers")) {
        g.mods = a[0].u;
        if (g.state) xkb_state_update_mask(g.state, g.mods, 0, 0, 0, 0, 0);
    } else if (!strcmp(name, "key")) {
        key_received(a[1].u, a[2].u);
    } else if (!strcmp(name, "get_data_device")) {
        g.device = make_resource(client, &ext_data_control_device_v1_interface, a[0].n);
    } else if (!strcmp(name, "create_data_source")) {
        make_resource(client, &ext_data_control_source_v1_interface, a[0].n);
    } else if (!strcmp(name, "offer")) {
        /* Ignoramos los MIME anunciados; pedimos MIME al hacer set_selection. */
    } else if (!strcmp(name, "set_selection")) {
        g.source = (struct wl_resource *)a[0].o;
        if (g.source) request_client_clipboard(g.source);
    } else if (!strcmp(name, "receive")) {
        const char *mime = a[0].s;
        int fd = a[1].h;
        if (mime && !strcmp(mime, HINT)) {
            queue_write(fd, g.offer_secret ? "secret" : "");
        } else if (mime && !strcmp(mime, MIME)) {
            queue_write(fd, g.offer_text ? g.offer_text : "");
        } else {
            close(fd);
        }
    }
    return 0;
}

static void send_offer(const char *text, bool secret) {
    if (!g.device) return;
    free(g.offer_text);
    g.offer_text = strdup(text);
    g.offer_secret = secret;
    struct wl_client *client = wl_resource_get_client(g.device);
    struct wl_resource *o = make_resource(client, &ext_data_control_offer_v1_interface, 0);
    if (!o) return;
    ext_data_control_device_v1_send_data_offer(g.device, o);
    ext_data_control_offer_v1_send_offer(o, MIME);
    if (secret) ext_data_control_offer_v1_send_offer(o, HINT);
    ext_data_control_device_v1_send_selection(g.device, o);
    wl_display_flush_clients(g.display);
}

static void handle_stdin_line(char *line) {
    if (!strncmp(line, "copy ", 5)) {
        send_offer(line + 5, false);
        printf("offered_copy %s\n", line + 5);
        fflush(stdout);
    } else if (!strncmp(line, "secret ", 7)) {
        send_offer(line + 7, true);
        printf("offered_secret\n");
        fflush(stdout);
    }
}

static void pump_stdin(void) {
    ssize_t n = read(STDIN_FILENO, g.inbuf + g.inlen, sizeof(g.inbuf) - g.inlen - 1);
    if (n <= 0) return;
    g.inlen += (size_t)n;
    g.inbuf[g.inlen] = 0;
    char *start = g.inbuf;
    char *nl;
    while ((nl = strchr(start, '\n')) != NULL) {
        *nl = 0;
        handle_stdin_line(start);
        start = nl + 1;
    }
    size_t rem = g.inlen - (size_t)(start - g.inbuf);
    memmove(g.inbuf, start, rem);
    g.inlen = rem;
}

static void pump_writes(void) {
    for (size_t i = 0; i < g.nwrites;) {
        struct pending_write *pw = &g.writes[i];
        ssize_t n = write(pw->fd, pw->data + pw->pos, pw->len - pw->pos);
        if (n > 0) pw->pos += (size_t)n;
        if (pw->pos >= pw->len || (n < 0 && errno != EAGAIN && errno != EWOULDBLOCK)) {
            close(pw->fd);
            free(pw->data);
            g.writes[i] = g.writes[--g.nwrites];
        } else {
            i++;
        }
    }
}

static void pump_reads(void) {
    for (size_t i = 0; i < g.nreads;) {
        struct pending_read *pr = &g.reads[i];
        if (pr->len + 1024 > pr->cap && pr->cap < CLIP_MAX) {
            size_t ncap = pr->cap * 2;
            char *nb = realloc(pr->data, ncap);
            if (!nb) break;
            pr->data = nb;
            pr->cap = ncap;
        }
        ssize_t n = read(pr->fd, pr->data + pr->len, pr->cap - pr->len - 1);
        if (n > 0) {
            pr->len += (size_t)n;
            i++;
        } else if (n == 0 || (n < 0 && errno != EAGAIN && errno != EWOULDBLOCK)) {
            pr->data[pr->len] = 0;
            printf("clipboard %s\n", pr->data);
            fflush(stdout);
            close(pr->fd);
            free(pr->data);
            g.reads[i] = g.reads[--g.nreads];
        } else {
            i++;
        }
    }
}

static void advertise(const struct wl_interface *iface) {
    wl_global_create(g.display, iface, 1, (void *)iface, on_bind);
}

int main(int argc, char **argv) {
    const char *sock = (argc > 1) ? argv[1] : "wayland-0";
    signal(SIGPIPE, SIG_IGN);
    signal(SIGTERM, on_term);
    signal(SIGINT, on_term);

    g.xkb = xkb_context_new(XKB_CONTEXT_NO_FLAGS);
    g.display = wl_display_create();
    if (!g.display || wl_display_add_socket(g.display, sock) != 0) {
        fprintf(stderr, "compositor: failed to bind %s\n", sock);
        return 1;
    }
    advertise(&wl_seat_interface);
    advertise(&zwlr_virtual_pointer_manager_v1_interface);
    advertise(&zwp_virtual_keyboard_manager_v1_interface);
    advertise(&ext_data_control_manager_v1_interface);

    struct wl_event_loop *loop = wl_display_get_event_loop(g.display);
    int wl_fd = wl_event_loop_get_fd(loop);
    printf("ready %s\n", sock);
    fflush(stdout);

    while (!g.stop) {
        wl_display_flush_clients(g.display);
        struct pollfd pfds[26];
        int nfds = 0;
        pfds[nfds++] = (struct pollfd){wl_fd, POLLIN, 0};
        pfds[nfds++] = (struct pollfd){STDIN_FILENO, POLLIN, 0};
        for (size_t i = 0; i < g.nreads; i++)
            pfds[nfds++] = (struct pollfd){g.reads[i].fd, POLLIN, 0};
        for (size_t i = 0; i < g.nwrites; i++)
            pfds[nfds++] = (struct pollfd){g.writes[i].fd, POLLOUT, 0};

        int rc = poll(pfds, (nfds_t)nfds, 100);
        if (rc < 0 && errno != EINTR) break;
        if (pfds[0].revents) wl_event_loop_dispatch(loop, 0);
        if (pfds[1].revents & POLLIN) pump_stdin();
        pump_reads();
        pump_writes();
    }

    free(g.offer_text);
    for (size_t i = 0; i < g.nwrites; i++) {
        close(g.writes[i].fd);
        free(g.writes[i].data);
    }
    for (size_t i = 0; i < g.nreads; i++) {
        close(g.reads[i].fd);
        free(g.reads[i].data);
    }
    wl_display_destroy_clients(g.display);
    wl_display_destroy(g.display);
    xkb_state_unref(g.state);
    xkb_context_unref(g.xkb);
    return 0;
}
