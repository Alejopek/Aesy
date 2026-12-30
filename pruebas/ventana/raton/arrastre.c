#define _GNU_SOURCE
#include "xdg-shell-client-protocol.h"
#include "seguridad.h"
#include <errno.h>
#include <fcntl.h>
#include <linux/input-event-codes.h>
#include <signal.h>
#include <poll.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>
#include <wayland-client.h>
#include <wayland-client-protocol.h>

#define DATA_LIMIT (1024U * 1024U)
#define WINDOW_WIDTH 180
#define WINDOW_HEIGHT 90

typedef struct app_state {
    struct wl_display *display;
    struct wl_registry *registry;
    struct wl_compositor *compositor;
    struct wl_shm *shm;
    struct wl_seat *seat;
    struct wl_pointer *pointer;
    struct wl_data_device_manager *data_manager;
    struct wl_data_device *data_device;
    struct wl_data_source *source;
    struct xdg_wm_base *wm_base;
    struct wl_surface *surface;
    struct xdg_surface *xdg_surface;
    struct xdg_toplevel *toplevel;
    struct wl_buffer *buffer;
    uint32_t compositor_name;
    uint32_t shm_name;
    uint32_t seat_name;
    uint32_t manager_name;
    uint32_t wm_base_name;
    uint32_t compositor_version;
    uint32_t shm_version;
    uint32_t seat_version;
    uint32_t manager_version;
    uint32_t wm_base_version;
    uint8_t *pixels;
    size_t payload_len;
    char *payload;
    int memfd;
    bool no_uri;
    bool configured;
    bool done;
    bool dragging;
} app_state;

static app_state app;

static uint32_t now_ms(void) {
    struct timespec now;
    if (clock_gettime(CLOCK_MONOTONIC, &now) < 0) return 0;
    return (uint32_t)((uint64_t)now.tv_sec * 1000U + (uint64_t)now.tv_nsec / 1000000U);
}

static int fail(const char *message) {
    fprintf(stderr, "%s\n", message);
    return 1;
}

static void registry_global(void *data, struct wl_registry *registry, uint32_t name,
                            const char *interface, uint32_t version) {
    app_state *state = data;
    (void)registry;
    (void)version;
    if (!strcmp(interface, wl_compositor_interface.name)) {
        state->compositor_name = name;
        state->compositor_version = version;
    } else if (!strcmp(interface, wl_shm_interface.name)) {
        state->shm_name = name;
        state->shm_version = version;
    } else if (!strcmp(interface, wl_seat_interface.name)) {
        state->seat_name = name;
        state->seat_version = version;
    } else if (!strcmp(interface, wl_data_device_manager_interface.name)) {
        state->manager_name = name;
        state->manager_version = version;
    } else if (!strcmp(interface, xdg_wm_base_interface.name)) {
        state->wm_base_name = name;
        state->wm_base_version = version;
    }
}

static void registry_remove(void *data, struct wl_registry *registry, uint32_t name) {
    (void)data;
    (void)registry;
    (void)name;
}

static const struct wl_registry_listener registry_listener = {
    .global = registry_global,
    .global_remove = registry_remove,
};

static void wm_ping(void *data, struct xdg_wm_base *wm_base, uint32_t serial) {
    (void)data;
    xdg_wm_base_pong(wm_base, serial);
}

static const struct xdg_wm_base_listener wm_listener = {
    .ping = wm_ping,
};

static void source_target(void *data, struct wl_data_source *source, const char *mime) {
    (void)data;
    (void)source;
    if (mime) printf("aceptado %s\n", mime);
}

static void source_send(void *data, struct wl_data_source *source, const char *mime, int fd) {
    app_state *state = data;
    (void)source;
    if (!mime || strcmp(mime, state->no_uri ? "text/plain" : "text/uri-list")) {
        close(fd);
        return;
    }
    int flags = fcntl(fd, F_GETFL);
    if (flags < 0 || fcntl(fd, F_SETFL, flags | O_NONBLOCK) < 0) {
        close(fd);
        return;
    }
    size_t written = 0;
    int64_t deadline = (int64_t)now_ms() + 2000;
    while (written < state->payload_len) {
        ssize_t n = write(fd, state->payload + written, state->payload_len - written);
        if (n > 0) {
            written += (size_t)n;
            continue;
        }
        if (n < 0 && errno == EINTR) continue;
        if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
            int64_t remaining = deadline - (int64_t)now_ms();
            if (remaining <= 0) break;
            struct pollfd p = {fd, POLLOUT, 0};
            int ready = poll(&p, 1, remaining > INT32_MAX ? INT32_MAX : (int)remaining);
            if (ready > 0 && (p.revents & POLLOUT)) continue;
        }
        break;
    }
    close(fd);
}

static void source_cancelled(void *data, struct wl_data_source *source) {
    app_state *state = data;
    (void)source;
    if (!state->done) printf("cancelado\n");
    state->done = true;
}

static void source_drop_performed(void *data, struct wl_data_source *source) {
    (void)data;
    (void)source;
    printf("soltado\n");
}

static void source_finished(void *data, struct wl_data_source *source) {
    app_state *state = data;
    (void)source;
    printf("terminado\n");
    state->done = true;
}

static void source_action(void *data, struct wl_data_source *source, uint32_t action) {
    (void)data;
    (void)source;
    printf("accion %u\n", action);
}

static const struct wl_data_source_listener source_listener = {
    .target = source_target,
    .send = source_send,
    .cancelled = source_cancelled,
    .dnd_drop_performed = source_drop_performed,
    .dnd_finished = source_finished,
    .action = source_action,
};

static void start_drag(uint32_t serial) {
    if (app.dragging || !app.data_device || !app.surface) return;
    app.source = wl_data_device_manager_create_data_source(app.data_manager);
    if (!app.source) {
        app.done = true;
        return;
    }
    if (wl_data_source_add_listener(app.source, &source_listener, &app) < 0) {
        app.done = true;
        return;
    }
    wl_data_source_offer(app.source, app.no_uri ? "text/plain" : "text/uri-list");
    if (wl_proxy_get_version((struct wl_proxy *)app.source) >= 3) {
        wl_data_source_set_actions(app.source, WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY);
    }
    wl_data_device_start_drag(app.data_device, app.source, app.surface, NULL, serial);
    app.dragging = true;
    printf("arrastrando\n");
    (void)wl_display_flush(app.display);
}

static void pointer_enter(void *data, struct wl_pointer *pointer, uint32_t serial,
                          struct wl_surface *surface, wl_fixed_t x, wl_fixed_t y) {
    (void)data;
    (void)pointer;
    (void)serial;
    (void)surface;
    (void)x;
    (void)y;
}

static void pointer_leave(void *data, struct wl_pointer *pointer, uint32_t serial,
                          struct wl_surface *surface) {
    (void)data;
    (void)pointer;
    (void)serial;
    (void)surface;
}

static void pointer_motion(void *data, struct wl_pointer *pointer, uint32_t time, wl_fixed_t x,
                           wl_fixed_t y) {
    (void)data;
    (void)pointer;
    (void)time;
    (void)x;
    (void)y;
}

static void pointer_button(void *data, struct wl_pointer *pointer, uint32_t serial, uint32_t time,
                           uint32_t button, uint32_t state) {
    (void)data;
    (void)pointer;
    (void)time;
    if (button == BTN_LEFT && state == WL_POINTER_BUTTON_STATE_PRESSED) start_drag(serial);
}

static void pointer_axis(void *data, struct wl_pointer *pointer, uint32_t time, uint32_t axis,
                         wl_fixed_t value) {
    (void)data;
    (void)pointer;
    (void)time;
    (void)axis;
    (void)value;
}

static void pointer_frame(void *data, struct wl_pointer *pointer) {
    (void)data;
    (void)pointer;
}

static void pointer_axis_source(void *data, struct wl_pointer *pointer, uint32_t source) {
    (void)data;
    (void)pointer;
    (void)source;
}

static void pointer_axis_stop(void *data, struct wl_pointer *pointer, uint32_t time,
                              uint32_t axis) {
    (void)data;
    (void)pointer;
    (void)time;
    (void)axis;
}

static void pointer_axis_discrete(void *data, struct wl_pointer *pointer, uint32_t axis,
                                  int32_t discrete) {
    (void)data;
    (void)pointer;
    (void)axis;
    (void)discrete;
}

static const struct wl_pointer_listener pointer_listener = {
    .enter = pointer_enter,
    .leave = pointer_leave,
    .motion = pointer_motion,
    .button = pointer_button,
    .axis = pointer_axis,
    .frame = pointer_frame,
    .axis_source = pointer_axis_source,
    .axis_stop = pointer_axis_stop,
    .axis_discrete = pointer_axis_discrete,
};

static void seat_capabilities(void *data, struct wl_seat *seat, uint32_t capabilities) {
    app_state *state = data;
    if ((capabilities & WL_SEAT_CAPABILITY_POINTER) && !state->pointer) {
        state->pointer = wl_seat_get_pointer(seat);
        if (state->pointer) wl_pointer_add_listener(state->pointer, &pointer_listener, state);
    }
    if (!(capabilities & WL_SEAT_CAPABILITY_POINTER) && state->pointer) {
        wl_pointer_destroy(state->pointer);
        state->pointer = NULL;
    }
}

static void seat_name(void *data, struct wl_seat *seat, const char *name) {
    (void)data;
    (void)seat;
    (void)name;
}

static const struct wl_seat_listener seat_listener = {
    .capabilities = seat_capabilities,
    .name = seat_name,
};

static void toplevel_configure(void *data, struct xdg_toplevel *toplevel, int32_t width,
                               int32_t height, struct wl_array *states) {
    (void)data;
    (void)toplevel;
    (void)width;
    (void)height;
    (void)states;
}

static void toplevel_close(void *data, struct xdg_toplevel *toplevel) {
    app_state *state = data;
    (void)toplevel;
    state->done = true;
}

static void toplevel_configure_bounds(void *data, struct xdg_toplevel *toplevel, int32_t width,
                                      int32_t height) {
    (void)data;
    (void)toplevel;
    (void)width;
    (void)height;
}

static void toplevel_wm_capabilities(void *data, struct xdg_toplevel *toplevel,
                                     struct wl_array *capabilities) {
    (void)data;
    (void)toplevel;
    (void)capabilities;
}

static const struct xdg_toplevel_listener toplevel_listener = {
    .configure = toplevel_configure,
    .close = toplevel_close,
    .configure_bounds = toplevel_configure_bounds,
    .wm_capabilities = toplevel_wm_capabilities,
};

static void draw_ready(void) {
    wl_surface_attach(app.surface, app.buffer, 0, 0);
    wl_surface_damage(app.surface, 0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
    wl_surface_commit(app.surface);
    app.configured = true;
    printf("listo\n");
}

static void xdg_surface_configure(void *data, struct xdg_surface *xdg_surface, uint32_t serial) {
    app_state *state = data;
    xdg_surface_ack_configure(xdg_surface, serial);
    if (!state->configured) draw_ready();
}

static const struct xdg_surface_listener xdg_surface_listener = {
    .configure = xdg_surface_configure,
};

static bool create_buffer(void) {
    size_t size = (size_t)WINDOW_WIDTH * WINDOW_HEIGHT * 4U;
    app.memfd = memfd_create("aesy-arrastre", MFD_CLOEXEC);
    if (app.memfd < 0 || ftruncate(app.memfd, (off_t)size) < 0) return false;
    app.pixels = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, app.memfd, 0);
    if (app.pixels == MAP_FAILED) {
        app.pixels = NULL;
        return false;
    }
    uint32_t *pixels = (uint32_t *)app.pixels;
    for (size_t i = 0; i < size / sizeof(*pixels); ++i) pixels[i] = 0xff30343bU;
    struct wl_shm_pool *pool = wl_shm_create_pool(app.shm, app.memfd, (int32_t)size);
    if (!pool) return false;
    app.buffer = wl_shm_pool_create_buffer(pool, 0, WINDOW_WIDTH, WINDOW_HEIGHT,
                                           WINDOW_WIDTH * 4, WL_SHM_FORMAT_ARGB8888);
    wl_shm_pool_destroy(pool);
    return app.buffer != NULL;
}

static bool build_window(void) {
    app.surface = wl_compositor_create_surface(app.compositor);
    if (!app.surface) return false;
    app.xdg_surface = xdg_wm_base_get_xdg_surface(app.wm_base, app.surface);
    if (!app.xdg_surface ||
        xdg_surface_add_listener(app.xdg_surface, &xdg_surface_listener, &app) < 0) return false;
    app.toplevel = xdg_surface_get_toplevel(app.xdg_surface);
    if (!app.toplevel ||
        xdg_toplevel_add_listener(app.toplevel, &toplevel_listener, &app) < 0) return false;
    xdg_toplevel_set_title(app.toplevel, "arrastre");
    xdg_toplevel_set_app_id(app.toplevel, "aesy-arrastre");
    xdg_toplevel_set_min_size(app.toplevel, WINDOW_WIDTH, WINDOW_HEIGHT);
    xdg_toplevel_set_max_size(app.toplevel, WINDOW_WIDTH, WINDOW_HEIGHT);
    if (!create_buffer()) return false;
    wl_surface_commit(app.surface);
    return wl_display_roundtrip(app.display) >= 0 && app.configured;
}

static void cleanup(void) {
    if (app.source) wl_data_source_destroy(app.source);
    if (app.data_device) {
        if (wl_proxy_get_version((struct wl_proxy *)app.data_device) >= 2) wl_data_device_release(app.data_device);
        else wl_data_device_destroy(app.data_device);
    }
    if (app.pointer) wl_pointer_destroy(app.pointer);
    if (app.seat) wl_seat_destroy(app.seat);
    if (app.buffer) wl_buffer_destroy(app.buffer);
    if (app.xdg_surface) xdg_surface_destroy(app.xdg_surface);
    if (app.toplevel) xdg_toplevel_destroy(app.toplevel);
    if (app.surface) wl_surface_destroy(app.surface);
    if (app.wm_base) xdg_wm_base_destroy(app.wm_base);
    if (app.data_manager) wl_data_device_manager_destroy(app.data_manager);
    if (app.shm) wl_shm_destroy(app.shm);
    if (app.compositor) wl_compositor_destroy(app.compositor);
    if (app.registry) wl_registry_destroy(app.registry);
    if (app.display) wl_display_disconnect(app.display);
    if (app.pixels) munmap(app.pixels, (size_t)WINDOW_WIDTH * WINDOW_HEIGHT * 4U);
    if (app.memfd >= 0) close(app.memfd);
    free(app.payload);
}

static bool make_payload(int argc, char **argv) {
    size_t total = 0;
    for (int i = 0; i < argc; ++i) {
        size_t length = strlen(argv[i]);
        if (length > DATA_LIMIT - total || DATA_LIMIT - total - length < 2U) return false;
        total += length + 2U;
    }
    app.payload = malloc(total ? total : 1U);
    if (!app.payload) return false;
    size_t at = 0;
    for (int i = 0; i < argc; ++i) {
        size_t length = strlen(argv[i]);
        memcpy(app.payload + at, argv[i], length);
        at += length;
        app.payload[at++] = '\r';
        app.payload[at++] = '\n';
    }
    app.payload_len = at;
    return argc > 0;
}

static int setup(void) {
    app.display = wl_display_connect(NULL);
    if (!app.display) return fail("no se pudo conectar a Wayland de prueba");
    app.registry = wl_display_get_registry(app.display);
    if (!app.registry || wl_registry_add_listener(app.registry, &registry_listener, &app) < 0 ||
        wl_display_roundtrip(app.display) < 0) return fail("no se pudieron descubrir los globals");
    if (!app.compositor_name || !app.shm_name || !app.seat_name || !app.manager_name ||
        !app.wm_base_name) return fail("faltan globals para la ventana de arrastre");
    app.compositor = wl_registry_bind(app.registry, app.compositor_name, &wl_compositor_interface,
                                      app.compositor_version < 4 ? app.compositor_version : 4);
    app.shm = wl_registry_bind(app.registry, app.shm_name, &wl_shm_interface,
                               app.shm_version < 1 ? app.shm_version : 1);
    app.seat = wl_registry_bind(app.registry, app.seat_name, &wl_seat_interface,
                                app.seat_version < 5 ? app.seat_version : 5);
    app.data_manager = wl_registry_bind(app.registry, app.manager_name,
                                        &wl_data_device_manager_interface,
                                        app.manager_version < 3 ? app.manager_version : 3);
    app.wm_base = wl_registry_bind(app.registry, app.wm_base_name, &xdg_wm_base_interface,
                                   app.wm_base_version < 6 ? app.wm_base_version : 6);
    if (!app.compositor || !app.shm || !app.seat || !app.data_manager || !app.wm_base) {
        return fail("no se pudieron enlazar globals Wayland");
    }
    if (xdg_wm_base_add_listener(app.wm_base, &wm_listener, &app) < 0 ||
        wl_seat_add_listener(app.seat, &seat_listener, &app) < 0) {
        return fail("no se pudieron instalar listeners Wayland");
    }
    app.data_device = wl_data_device_manager_get_data_device(app.data_manager, app.seat);
    if (!app.data_device || !build_window() || !app.pointer) {
        return fail("no se pudo crear la ventana y el data device");
    }
    return 0;
}

int main(int argc, char **argv) {
    if (!aesy_prueba_wayland_seguro()) return fail("sesión Wayland de prueba rechazada");
    signal(SIGPIPE, SIG_IGN);
    app.memfd = -1;
    int first = 1;
    if (first < argc && !strcmp(argv[first], "--sin-uri")) {
        app.no_uri = true;
        first++;
    }
    if (!make_payload(argc - first, &argv[first])) return fail("lista de URI vacía o mayor de 1 MiB");
    if (setup() != 0) {
        cleanup();
        return 1;
    }
    setbuf(stdout, NULL);
    while (!app.done) {
        if (wl_display_dispatch(app.display) < 0) {
            cleanup();
            return fail("se cerró Wayland durante el arrastre");
        }
    }
    cleanup();
    return 0;
}
