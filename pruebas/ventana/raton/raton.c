#define _GNU_SOURCE
#include "wlr-virtual-pointer-unstable-v1-client-protocol.h"
#include "seguridad.h"
#include <errno.h>
#include <limits.h>
#include <linux/input-event-codes.h>
#include <linux/input-event-codes.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <wayland-client.h>

#define OUTPUT_CAP 32

typedef struct output_entry {
    struct wl_output *proxy;
    char name[128];
} output_entry;

typedef struct client_state {
    struct wl_display *display;
    struct wl_registry *registry;
    struct wl_seat *seat;
    struct wl_output *output;
    struct zwlr_virtual_pointer_manager_v1 *manager;
    struct zwlr_virtual_pointer_v1 *pointer;
    output_entry outputs[OUTPUT_CAP];
    size_t output_count;
    const char *wanted_output;
    bool pressed;
} client_state;

static client_state state;

static uint32_t now_ms(void) {
    struct timespec now;
    if (clock_gettime(CLOCK_MONOTONIC, &now) < 0) return 0;
    return (uint32_t)((uint64_t)now.tv_sec * 1000U + (uint64_t)now.tv_nsec / 1000000U);
}

static void output_geometry(void *data, struct wl_output *output, int32_t x, int32_t y,
                            int32_t physical_width, int32_t physical_height, int32_t subpixel,
                            const char *make, const char *model, int32_t transform) {
    (void)data;
    (void)output;
    (void)x;
    (void)y;
    (void)physical_width;
    (void)physical_height;
    (void)subpixel;
    (void)make;
    (void)model;
    (void)transform;
}

static void output_mode(void *data, struct wl_output *output, uint32_t flags, int32_t width,
                        int32_t height, int32_t refresh) {
    (void)data;
    (void)output;
    (void)flags;
    (void)width;
    (void)height;
    (void)refresh;
}

static void output_done(void *data, struct wl_output *output) {
    (void)data;
    (void)output;
}

static void output_scale(void *data, struct wl_output *output, int32_t factor) {
    (void)data;
    (void)output;
    (void)factor;
}

static void output_name(void *data, struct wl_output *output, const char *name) {
    output_entry *entry = data;
    if (strlen(name) >= sizeof(entry->name)) return;
    strcpy(entry->name, name);
    if (!strcmp(name, state.wanted_output)) state.output = output;
}

static void output_description(void *data, struct wl_output *output, const char *description) {
    (void)data;
    (void)output;
    (void)description;
}

static const struct wl_output_listener output_listener = {
    .geometry = output_geometry,
    .mode = output_mode,
    .done = output_done,
    .scale = output_scale,
    .name = output_name,
    .description = output_description,
};

static void registry_global(void *data, struct wl_registry *registry, uint32_t name,
                            const char *interface, uint32_t version) {
    client_state *client = data;
    if (!strcmp(interface, wl_seat_interface.name) && !client->seat) {
        uint32_t bind_version = version < 1 ? 1 : 1;
        client->seat = wl_registry_bind(registry, name, &wl_seat_interface, bind_version);
    } else if (!strcmp(interface, zwlr_virtual_pointer_manager_v1_interface.name) &&
               !client->manager) {
        uint32_t bind_version = version < 2 ? version : 2;
        client->manager = wl_registry_bind(registry, name,
                                           &zwlr_virtual_pointer_manager_v1_interface,
                                           bind_version);
    } else if (!strcmp(interface, wl_output_interface.name) &&
               client->output_count < OUTPUT_CAP) {
        output_entry *entry = &client->outputs[client->output_count++];
        uint32_t bind_version = version < 4 ? version : 4;
        entry->proxy = wl_registry_bind(registry, name, &wl_output_interface, bind_version);
        if (entry->proxy) wl_output_add_listener(entry->proxy, &output_listener, entry);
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

static bool parse_unsigned(const char *token, uint32_t *out) {
    char *end = NULL;
    errno = 0;
    unsigned long value = strtoul(token, &end, 10);
    if (errno || !end || *end || value > UINT32_MAX) return false;
    *out = (uint32_t)value;
    return true;
}

static bool parse_signed(const char *token, int32_t *out) {
    char *end = NULL;
    errno = 0;
    long value = strtol(token, &end, 10);
    if (errno || !end || *end || value < INT32_MIN || value > INT32_MAX) return false;
    *out = (int32_t)value;
    return true;
}

static bool no_more_tokens(char *save) {
    return strtok_r(NULL, " \t\r\n", &save) == NULL;
}

static bool roundtrip(void) {
    zwlr_virtual_pointer_v1_frame(state.pointer);
    return wl_display_roundtrip(state.display) >= 0;
}

static bool command(char *line) {
    char *save = NULL;
    char *verb = strtok_r(line, " \t\r\n", &save);
    if (!verb) return true;
    if (!strcmp(verb, "mover")) {
        char *x_token = strtok_r(NULL, " \t\r\n", &save);
        char *y_token = strtok_r(NULL, " \t\r\n", &save);
        char *w_token = strtok_r(NULL, " \t\r\n", &save);
        char *h_token = strtok_r(NULL, " \t\r\n", &save);
        uint32_t x;
        uint32_t y;
        uint32_t width;
        uint32_t height;
        if (!x_token || !y_token || !w_token || !h_token) return false;
        if (!parse_unsigned(x_token, &x) || !parse_unsigned(y_token, &y) ||
            !parse_unsigned(w_token, &width) || !parse_unsigned(h_token, &height)) return false;
        if (!width || !height || x >= width || y >= height || !no_more_tokens(save)) return false;
        zwlr_virtual_pointer_v1_motion_absolute(state.pointer, now_ms(), x, y, width, height);
    } else if (!strcmp(verb, "apretar")) {
        if (state.pressed || !no_more_tokens(save)) return false;
        zwlr_virtual_pointer_v1_button(state.pointer, now_ms(), BTN_LEFT,
                                       WL_POINTER_BUTTON_STATE_PRESSED);
        state.pressed = true;
    } else if (!strcmp(verb, "soltar")) {
        if (!state.pressed || !no_more_tokens(save)) return false;
        zwlr_virtual_pointer_v1_button(state.pointer, now_ms(), BTN_LEFT,
                                       WL_POINTER_BUTTON_STATE_RELEASED);
        state.pressed = false;
    } else if (!strcmp(verb, "clic")) {
        if (state.pressed || !no_more_tokens(save)) return false;
        uint32_t time = now_ms();
        zwlr_virtual_pointer_v1_button(state.pointer, time, BTN_LEFT,
                                       WL_POINTER_BUTTON_STATE_PRESSED);
        zwlr_virtual_pointer_v1_button(state.pointer, time, BTN_LEFT,
                                       WL_POINTER_BUTTON_STATE_RELEASED);
    } else if (!strcmp(verb, "rueda")) {
        char *amount_token = strtok_r(NULL, " \t\r\n", &save);
        int32_t amount;
        if (!amount_token || !parse_signed(amount_token, &amount) || !no_more_tokens(save)) {
            return false;
        }
        zwlr_virtual_pointer_v1_axis(state.pointer, now_ms(), WL_POINTER_AXIS_VERTICAL_SCROLL,
                                     wl_fixed_from_int(amount));
    } else if (!strcmp(verb, "esperar")) {
        char *duration_token = strtok_r(NULL, " \t\r\n", &save);
        uint32_t duration;
        if (!duration_token || !parse_unsigned(duration_token, &duration) || duration > 60000 ||
            !no_more_tokens(save)) return false;
        struct timespec wait = {.tv_sec = (time_t)(duration / 1000),
                                .tv_nsec = (long)(duration % 1000) * 1000000L};
        while (nanosleep(&wait, &wait) < 0) {
            if (errno != EINTR) return false;
        }
    } else {
        return false;
    }
    return roundtrip();
}

static int fail(const char *message) {
    fprintf(stderr, "%s\n", message);
    return 1;
}

int main(int argc, char **argv) {
    if (!aesy_prueba_wayland_seguro()) return fail("sesión Wayland de prueba rechazada");
    if (argc != 2 || !argv[1][0]) return fail("uso: raton NOMBRE_SALIDA");
    state.wanted_output = argv[1];
    state.display = wl_display_connect(NULL);
    if (!state.display) return fail("no se pudo conectar a Wayland de prueba");
    state.registry = wl_display_get_registry(state.display);
    if (!state.registry || wl_registry_add_listener(state.registry, &registry_listener, &state) < 0 ||
        wl_display_roundtrip(state.display) < 0 || wl_display_roundtrip(state.display) < 0) {
        wl_display_disconnect(state.display);
        return fail("no se pudieron descubrir los globals Wayland");
    }
    if (!state.seat || !state.manager || !state.output ||
        zwlr_virtual_pointer_manager_v1_get_version(state.manager) < 2) {
        wl_display_disconnect(state.display);
        return fail("falta asiento, salida o virtual-pointer v2");
    }
    state.pointer = zwlr_virtual_pointer_manager_v1_create_virtual_pointer_with_output(
        state.manager, state.seat, state.output);
    if (!state.pointer) {
        wl_display_disconnect(state.display);
        return fail("no se pudo crear el puntero de prueba");
    }
    char *line = NULL;
    size_t capacity = 0;
    ssize_t count;
    while ((count = getline(&line, &capacity, stdin)) >= 0) {
        (void)count;
        if (!command(line)) {
            free(line);
            wl_display_disconnect(state.display);
            return fail("orden inválida o error de Wayland");
        }
    }
    free(line);
    if (ferror(stdin)) {
        wl_display_disconnect(state.display);
        return fail("falló la lectura de órdenes");
    }
    if (state.pressed) {
        zwlr_virtual_pointer_v1_button(state.pointer, now_ms(), BTN_LEFT,
                                       WL_POINTER_BUTTON_STATE_RELEASED);
        (void)roundtrip();
    }
    zwlr_virtual_pointer_v1_destroy(state.pointer);
    zwlr_virtual_pointer_manager_v1_destroy(state.manager);
    wl_display_disconnect(state.display);
    return 0;
}
