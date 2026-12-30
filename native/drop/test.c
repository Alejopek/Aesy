#define _GNU_SOURCE
#include "aesy_drop.h"
#include <assert.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>
#include <wayland-client-protocol.h>
#include <wayland-client.h>
#include <wayland-server-protocol.h>
#include <wayland-server.h>

enum { LIST_CAP = 1048577, MIME_CAP = 8, PUMP_CAP = 1000000 };

typedef struct fixture {
    struct wl_display *server;
    struct wl_client *client;
    struct wl_display *display;
    struct wl_resource *seat_resource;
    struct wl_resource *manager_resource;
    struct wl_resource *device_resource;
    struct wl_resource *surface_resource;
    struct wl_data_device *device;
    struct wl_data_device_manager *manager;
    struct wl_seat *seat;
    struct wl_compositor *compositor;
    struct wl_registry *registry;
    struct wl_surface *surface;
    uint32_t seat_name;
    uint32_t manager_name;
    uint32_t compositor_name;
    const char *mimes[MIME_CAP];
    size_t mime_count;
    uint8_t payload[LIST_CAP];
    size_t payload_len;
    size_t payload_pos;
    int pending_write;
    int stalled_write;
    char accepted[32];
    const char *accepted_mime;
    uint32_t actions;
    uint32_t preferred;
    unsigned receives;
    unsigned accepts;
    bool accepted_null;
    unsigned finishes;
    unsigned destroys;
    unsigned device_releases;
    unsigned device_creates;
    unsigned ui_offers;
    unsigned ui_selections;
    unsigned ui_enters;
    unsigned ui_leaves;
    unsigned ui_motions;
    unsigned seat_events;
    struct wl_data_offer *ui_offer;
    struct wl_data_offer *selected_offer;
    char seen_mimes[MIME_CAP][32];
    size_t seen_mime_count;
    unsigned loops;
} fixture;
static fixture f;
static const struct wl_data_device_listener ui_device_listener;
static const struct wl_seat_listener ui_seat_listener;
static const struct wl_data_offer_listener ui_offer_listener;
static void pump(void);
static void until_globals(void);
static void until_server_objects(void);

static struct wl_resource *resource(struct wl_client *client, const struct wl_interface *interface,
                                    int version, uint32_t id, const void *implementation,
                                    void *data) {
    struct wl_resource *r = wl_resource_create(client, interface, version, id);
    assert(r);
    wl_resource_set_implementation(r, implementation, data, NULL);
    return r;
}

static void manager_create_source(struct wl_client *client, struct wl_resource *manager,
                                  uint32_t id) {
    (void)manager;
    resource(client, &wl_data_source_interface, 3, id, NULL, NULL);
}

static void offer_accept(struct wl_client *client, struct wl_resource *offer, uint32_t serial,
                         const char *mime) {
    (void)client;
    (void)offer;
    (void)serial;
    f.accepts++;
    f.accepted_null = mime == NULL;
    f.accepted[0] = '\0';
    if (mime) {
        assert(strlen(mime) < sizeof(f.accepted));
        strcpy(f.accepted, mime);
        f.accepted_mime = f.accepted;
    } else {
        f.accepted_mime = NULL;
    }
}

static void offer_receive(struct wl_client *client, struct wl_resource *offer, const char *mime,
                          int fd) {
    (void)client;
    (void)offer;
    assert(mime && !strcmp(mime, "text/uri-list"));
    assert(f.pending_write == -1 && f.stalled_write == -1);
    f.receives++;
    if (f.payload_len == SIZE_MAX) {
        f.stalled_write = fd;
        return;
    }
    f.pending_write = fd;
}

static void offer_finish(struct wl_client *client, struct wl_resource *offer) {
    (void)client;
    (void)offer;
    f.finishes++;
}

static void offer_set_actions(struct wl_client *client, struct wl_resource *offer, uint32_t actions,
                              uint32_t preferred) {
    (void)client;
    f.actions = actions;
    f.preferred = preferred;
    if (actions == WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY) {
        wl_data_offer_send_source_actions(offer, actions);
        wl_data_offer_send_action(offer, preferred);
    } else {
        wl_data_offer_send_source_actions(offer, actions);
        wl_data_offer_send_action(offer, WL_DATA_DEVICE_MANAGER_DND_ACTION_NONE);
    }
}

static void offer_destroy(struct wl_client *client, struct wl_resource *offer) {
    (void)client;
    f.destroys++;
    wl_resource_destroy(offer);
}

static const struct wl_data_offer_interface offer_implementation = {.accept = offer_accept,
                                                                    .receive = offer_receive,
                                                                    .destroy = offer_destroy,
                                                                    .finish = offer_finish,
                                                                    .set_actions =
                                                                        offer_set_actions};

static void device_start_drag(struct wl_client *client, struct wl_resource *device,
                              struct wl_resource *source, struct wl_resource *origin,
                              struct wl_resource *icon, uint32_t serial) {
    (void)client;
    (void)device;
    (void)source;
    (void)origin;
    (void)icon;
    (void)serial;
}

static void device_set_selection(struct wl_client *client, struct wl_resource *device,
                                 struct wl_resource *source, uint32_t serial) {
    (void)client;
    (void)device;
    (void)source;
    (void)serial;
}

static void device_release(struct wl_client *client, struct wl_resource *device) {
    (void)client;
    f.device_releases++;
    wl_resource_destroy(device);
}

static const struct wl_data_device_interface device_implementation = {
    .start_drag = device_start_drag,
    .set_selection = device_set_selection,
    .release = device_release};

static void manager_get_device(struct wl_client *client, struct wl_resource *manager, uint32_t id,
                               struct wl_resource *seat) {
    (void)manager;
    assert(seat == f.seat_resource);
    f.device_resource =
        resource(client, &wl_data_device_interface, 3, id, &device_implementation, NULL);
    f.device_creates++;
}

static const struct wl_data_device_manager_interface manager_implementation = {
    .create_data_source = manager_create_source, .get_data_device = manager_get_device};

static void surface_destroy(struct wl_client *client, struct wl_resource *surface) {
    (void)client;
    wl_resource_destroy(surface);
}
static const struct wl_surface_interface surface_implementation = {.destroy = surface_destroy};

static void compositor_create_surface(struct wl_client *client, struct wl_resource *compositor,
                                      uint32_t id) {
    (void)compositor;
    f.surface_resource =
        resource(client, &wl_surface_interface, 1, id, &surface_implementation, NULL);
}

static void compositor_create_region(struct wl_client *client, struct wl_resource *compositor,
                                     uint32_t id) {
    (void)compositor;
    resource(client, &wl_region_interface, 1, id, NULL, NULL);
}

static const struct wl_compositor_interface compositor_implementation = {
    .create_surface = compositor_create_surface, .create_region = compositor_create_region};

static void seat_get_pointer(struct wl_client *client, struct wl_resource *seat, uint32_t id) {
    (void)seat;
    resource(client, &wl_pointer_interface, 3, id, NULL, NULL);
}

static void seat_get_keyboard(struct wl_client *client, struct wl_resource *seat, uint32_t id) {
    (void)seat;
    resource(client, &wl_keyboard_interface, 3, id, NULL, NULL);
}

static void seat_get_touch(struct wl_client *client, struct wl_resource *seat, uint32_t id) {
    (void)seat;
    resource(client, &wl_touch_interface, 3, id, NULL, NULL);
}

static void seat_release(struct wl_client *client, struct wl_resource *seat) {
    (void)client;
    wl_resource_destroy(seat);
}

static const struct wl_seat_interface seat_implementation = {.get_pointer = seat_get_pointer,
                                                             .get_keyboard = seat_get_keyboard,
                                                             .get_touch = seat_get_touch,
                                                             .release = seat_release};

static void bind_seat(struct wl_client *client, void *data, uint32_t version, uint32_t id) {
    (void)data;
    f.seat_resource =
        resource(client, &wl_seat_interface, (int)version, id, &seat_implementation, NULL);
    wl_seat_send_capabilities(f.seat_resource,
                              WL_SEAT_CAPABILITY_POINTER | WL_SEAT_CAPABILITY_KEYBOARD);
}

static void bind_manager(struct wl_client *client, void *data, uint32_t version, uint32_t id) {
    (void)data;
    f.manager_resource = resource(client, &wl_data_device_manager_interface, (int)version, id,
                                  &manager_implementation, NULL);
}

static void bind_compositor(struct wl_client *client, void *data, uint32_t version, uint32_t id) {
    (void)data;
    resource(client, &wl_compositor_interface, (int)version, id, &compositor_implementation, NULL);
}

static void registry_global(void *data, struct wl_registry *registry, uint32_t name,
                            const char *interface, uint32_t version) {
    (void)data;
    if (!strcmp(interface, "wl_seat")) {
        f.seat = wl_registry_bind(registry, name, &wl_seat_interface, version > 3 ? 3 : version);
        assert(f.seat);
        assert(wl_seat_add_listener(f.seat, &ui_seat_listener, NULL) == 0);
    } else if (!strcmp(interface, "wl_data_device_manager")) {
        f.manager_name = name;
    } else if (!strcmp(interface, "wl_compositor")) {
        f.compositor_name = name;
    }
}

static void registry_remove(void *data, struct wl_registry *registry, uint32_t name) {
    (void)data;
    (void)registry;
    (void)name;
}

static const struct wl_registry_listener registry_listener = {.global = registry_global,
                                                              .global_remove = registry_remove};

static void ui_mime(void *data, struct wl_data_offer *offer, const char *mime) {
    (void)data;
    assert(offer == f.ui_offer);
    assert(f.seen_mime_count < MIME_CAP);
    assert(strlen(mime) < sizeof(f.seen_mimes[0]));
    strcpy(f.seen_mimes[f.seen_mime_count++], mime);
}

static void ui_source_actions(void *data, struct wl_data_offer *offer, uint32_t actions) {
    (void)data;
    (void)offer;
    (void)actions;
}

static void ui_action(void *data, struct wl_data_offer *offer, uint32_t action) {
    (void)data;
    (void)offer;
    (void)action;
}

static const struct wl_data_offer_listener ui_offer_listener = {
    .offer = ui_mime, .source_actions = ui_source_actions, .action = ui_action};

static void ui_data_offer(void *data, struct wl_data_device *device, struct wl_data_offer *offer) {
    (void)data;
    assert(device == f.device);
    f.ui_offer = offer;
    f.ui_offers++;
    f.seen_mime_count = 0;
    assert(wl_data_offer_add_listener(offer, &ui_offer_listener, NULL) == 0);
}

static void ui_enter(void *data, struct wl_data_device *device, uint32_t serial,
                     struct wl_surface *surface, wl_fixed_t x, wl_fixed_t y,
                     struct wl_data_offer *offer) {
    (void)data;
    (void)device;
    (void)serial;
    (void)surface;
    (void)x;
    (void)y;
    (void)offer;
    f.ui_enters++;
}

static void ui_leave(void *data, struct wl_data_device *device) {
    (void)data;
    (void)device;
    f.ui_leaves++;
}

static void ui_motion(void *data, struct wl_data_device *device, uint32_t time, wl_fixed_t x,
                      wl_fixed_t y) {
    (void)data;
    (void)device;
    (void)time;
    (void)x;
    (void)y;
    f.ui_motions++;
}

static void ui_drop(void *data, struct wl_data_device *device) {
    (void)data;
    (void)device;
    assert(false);
}

static void ui_selection(void *data, struct wl_data_device *device, struct wl_data_offer *offer) {
    (void)data;
    assert(device == f.device);
    f.ui_selections++;
    if (f.selected_offer && f.selected_offer != offer) {
        wl_data_offer_destroy(f.selected_offer);
    }
    if (offer) {
        f.selected_offer = offer;
    } else {
        f.selected_offer = NULL;
        f.ui_offer = NULL;
    }
}

static const struct wl_data_device_listener ui_device_listener = {.data_offer = ui_data_offer,
                                                                  .enter = ui_enter,
                                                                  .leave = ui_leave,
                                                                  .motion = ui_motion,
                                                                  .drop = ui_drop,
                                                                  .selection = ui_selection};

static void ui_seat_capabilities(void *data, struct wl_seat *seat, uint32_t capabilities) {
    (void)data;
    assert(seat == f.seat);
    assert(capabilities == (WL_SEAT_CAPABILITY_POINTER | WL_SEAT_CAPABILITY_KEYBOARD));
    f.seat_events++;
}

static void ui_seat_name(void *data, struct wl_seat *seat, const char *name) {
    (void)data;
    (void)seat;
    (void)name;
}

static const struct wl_seat_listener ui_seat_listener = {.capabilities = ui_seat_capabilities,
                                                         .name = ui_seat_name};

static void connect_client(void) {
    memset(&f, 0, sizeof(f));
    f.pending_write = -1;
    f.stalled_write = -1;
    int fd[2];
    assert(socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, fd) == 0);
    f.server = wl_display_create();
    assert(f.server);
    f.client = wl_client_create(f.server, fd[0]);
    assert(f.client);
    f.display = wl_display_connect_to_fd(fd[1]);
    assert(f.display);
    assert(wl_global_create(f.server, &wl_seat_interface, 3, NULL, bind_seat));
    assert(wl_global_create(f.server, &wl_data_device_manager_interface, 3, NULL, bind_manager));
    assert(wl_global_create(f.server, &wl_compositor_interface, 4, NULL, bind_compositor));
    f.registry = wl_display_get_registry(f.display);
    assert(f.registry);
    assert(wl_registry_add_listener(f.registry, &registry_listener, NULL) == 0);
    f.pending_write = -1;
    f.stalled_write = -1;
    f.payload_len = sizeof("file:///tmp/uri\r\n") - 1;
    memcpy(f.payload, "file:///tmp/uri\r\n", f.payload_len);
    until_globals();
    f.manager = wl_registry_bind(f.registry, f.manager_name, &wl_data_device_manager_interface, 3);
    f.compositor = wl_registry_bind(f.registry, f.compositor_name, &wl_compositor_interface, 4);
    assert(f.manager && f.compositor);
    f.device = wl_data_device_manager_get_data_device(f.manager, f.seat);
    f.surface = wl_compositor_create_surface(f.compositor);
    assert(f.device && f.surface);
    assert(wl_data_device_add_listener(f.device, &ui_device_listener, NULL) == 0);
    until_server_objects();
}

static void pump(void) {
    assert(++f.loops < PUMP_CAP);
    if (f.pending_write >= 0) {
        ssize_t n =
            write(f.pending_write, f.payload + f.payload_pos, f.payload_len - f.payload_pos);
        if (n > 0) {
            f.payload_pos += (size_t)n;
            if (f.payload_pos == f.payload_len) {
                close(f.pending_write);
                f.pending_write = -1;
            }
        } else {
            assert(errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR);
        }
    }
    (void)wl_display_flush(f.display);
    assert(wl_event_loop_dispatch(wl_display_get_event_loop(f.server), 0) >= 0);
    wl_display_flush_clients(f.server);
    if (wl_display_prepare_read(f.display) == 0) {
        struct pollfd p = {wl_display_get_fd(f.display), POLLIN, 0};
        int ready = poll(&p, 1, 0);
        assert(ready >= 0);
        if (ready && (p.revents & POLLIN)) {
            assert(wl_display_read_events(f.display) == 0);
        } else {
            wl_display_cancel_read(f.display);
        }
    }
    assert(wl_display_dispatch_pending(f.display) >= 0);
    assert(aesy_drop_dispatch() >= 0);
}

static void until_globals(void) {
    for (unsigned i = 0; i < 100 && (!f.seat || !f.manager_name || !f.compositor_name); ++i) {
        pump();
    }
    assert(f.seat && f.manager_name && f.compositor_name);
}

static void until_server_objects(void) {
    for (unsigned i = 0; i < 100 && (!f.device_resource || !f.surface_resource); ++i) {
        pump();
    }
    assert(f.device_resource && f.surface_resource);
}

static struct wl_resource *send_offer(bool selection, bool enter, const char *const *mimes,
                                      size_t count) {
    assert(count <= MIME_CAP);
    struct wl_resource *offer =
        resource(f.client, &wl_data_offer_interface, 3, 0, &offer_implementation, NULL);
    f.accepted_mime = NULL;
    f.accepted[0] = '\0';
    f.accepts = 0;
    f.accepted_null = false;
    f.actions = UINT32_MAX;
    f.preferred = UINT32_MAX;
    f.mime_count = count;
    for (size_t i = 0; i < count; ++i) {
        f.mimes[i] = mimes[i];
    }
    wl_data_device_send_data_offer(f.device_resource, offer);
    for (size_t i = 0; i < count; ++i) {
        wl_data_offer_send_offer(offer, mimes[i]);
    }
    if (selection) {
        wl_data_device_send_selection(f.device_resource, offer);
    }
    if (enter) {
        wl_data_device_send_enter(f.device_resource, 101, f.surface_resource, wl_fixed_from_int(1),
                                  wl_fixed_from_int(2), offer);
    }
    wl_display_flush_clients(f.server);
    return offer;
}

static void wait_actions(uint32_t expected) {
    for (unsigned i = 0; i < 100 && f.actions == UINT32_MAX; ++i) {
        pump();
    }
    assert(f.actions == expected && f.preferred == expected);
}

static void send_drop(void) {
    wl_data_device_send_drop(f.device_resource);
    wl_display_flush_clients(f.server);
    pump();
}

static void wait_received(unsigned target) {
    for (unsigned i = 0; i < 100 && f.receives < target; ++i) {
        pump();
    }
    assert(f.receives >= target);
}

static int64_t take_until(uint8_t *out, size_t cap) {
    int64_t got = 0;
    for (unsigned i = 0; i < PUMP_CAP && got == 0; ++i) {
        pump();
        got = aesy_drop_take(out, cap);
    }
    return got;
}

static void disconnect_fixture(bool abrupt) {
    if (f.pending_write >= 0) {
        close(f.pending_write);
        f.pending_write = -1;
    }
    if (f.stalled_write >= 0) {
        close(f.stalled_write);
        f.stalled_write = -1;
    }
    if (f.ui_offer && f.ui_offer != f.selected_offer) {
        wl_data_offer_destroy(f.ui_offer);
    }
    if (f.selected_offer) {
        wl_data_offer_destroy(f.selected_offer);
    }
    if (f.device) {
        wl_data_device_release(f.device);
    }
    wl_surface_destroy(f.surface);
    wl_compositor_destroy(f.compositor);
    wl_data_device_manager_destroy(f.manager);
    wl_proxy_destroy((struct wl_proxy *)f.seat);
    wl_registry_destroy(f.registry);
    (void)wl_display_flush(f.display);
    if (!abrupt) {
        assert(wl_event_loop_dispatch(wl_display_get_event_loop(f.server), 0) >= 0);
    }
    wl_display_disconnect(f.display);
    f.display = NULL;
    wl_display_destroy_clients(f.server);
    wl_display_destroy(f.server);
    f.server = NULL;
}

static void test_uri_drop(void) {
    static const char *const mimes[] = {"image/png", "text/uri-list"};
    connect_client();
    (void)send_offer(false, true, mimes, 2);
    wait_actions(WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY);
    assert(aesy_drop_hover() == 1);
    assert(f.accepts == 1 && !f.accepted_null);
    assert(f.accepted_mime && !strcmp(f.accepted_mime, "text/uri-list"));
    send_drop();
    wait_received(1);
    uint8_t out[sizeof(f.payload)];
    int64_t n = take_until(out, sizeof(out));
    assert(n == (int64_t)f.payload_len);
    assert(!memcmp(out, "file:///tmp/uri\r\n", (size_t)n));
    for (unsigned i = 0; i < 100 && (!f.finishes || !f.destroys); ++i) {
        pump();
    }
    assert(f.finishes == 1 && f.destroys == 1 && aesy_drop_hover() == 0);
    printf("OK LI-1 arrastre URI, hover, receive, finish y destroy\n");
    disconnect_fixture(false);
}

static void test_no_uri(void) {
    static const char *const mimes[] = {"image/png", "text/plain"};
    connect_client();
    (void)send_offer(false, true, mimes, 2);
    wait_actions(WL_DATA_DEVICE_MANAGER_DND_ACTION_NONE);
    assert(aesy_drop_hover() == 0);
    assert(f.accepts == 1 && f.accepted_null);
    assert(f.accepted_mime == NULL);
    send_drop();
    pump();
    uint8_t out[1];
    assert(aesy_drop_take(out, sizeof(out)) == 0);
    assert(f.receives == 0 && f.finishes == 0);
    wl_data_device_send_leave(f.device_resource);
    wl_display_flush_clients(f.server);
    for (unsigned i = 0; i < 100 && f.destroys < 1; ++i) {
        pump();
    }
    assert(f.destroys == 1);
    printf("OK LI-1 oferta sin URI, accept NULL y acciones NONE\n");
    disconnect_fixture(false);
}

static void test_clipboard(void) {
    static const char *const first[] = {"image/png", "text/plain", "text/uri-list"};
    static const char *const second[] = {"text/plain", "text/uri-list"};
    connect_client();
    (void)send_offer(true, false, first, 3);
    pump();
    assert(f.ui_offers == 1 && f.ui_selections == 1);
    assert(f.seen_mime_count == 3);
    assert(!strcmp(f.seen_mimes[0], first[0]) && !strcmp(f.seen_mimes[1], first[1]) &&
           !strcmp(f.seen_mimes[2], first[2]));
    (void)send_offer(true, false, second, 2);
    pump();
    assert(f.ui_offers == 2 && f.ui_selections == 2);
    assert(f.seen_mime_count == 2 && !strcmp(f.seen_mimes[0], second[0]) &&
           !strcmp(f.seen_mimes[1], second[1]));
    wl_data_device_send_selection(f.device_resource, NULL);
    wl_display_flush_clients(f.server);
    pump();
    assert(f.ui_selections == 3 && f.selected_offer == NULL);
    pump();
    assert(f.destroys == 2);
    printf("OK LI-1 portapapeles reenvía mimes ordenados, reemplazo y selection NULL\n");
    disconnect_fixture(false);
}

static void test_leave_and_two_drops(void) {
    static const char *const uri[] = {"text/uri-list"};
    connect_client();
    (void)send_offer(false, true, uri, 1);
    wait_actions(WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY);
    wl_data_device_send_leave(f.device_resource);
    wl_data_device_send_drop(f.device_resource);
    wl_display_flush_clients(f.server);
    pump();
    assert(aesy_drop_hover() == 0 && f.receives == 0);
    (void)send_offer(false, true, uri, 1);
    wait_actions(WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY);
    send_drop();
    wait_received(1);
    wl_data_device_send_leave(f.device_resource);
    wl_display_flush_clients(f.server);
    pump();
    uint8_t out[128];
    int64_t n = take_until(out, sizeof(out));
    assert(n == (int64_t)f.payload_len && !memcmp(out, f.payload, (size_t)n));
    f.payload_len = SIZE_MAX;
    (void)send_offer(false, true, uri, 1);
    wait_actions(WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY);
    send_drop();
    wait_received(2);
    assert(f.stalled_write >= 0);
    f.payload_len = sizeof("file:///tmp/second\r\n") - 1;
    f.payload_pos = 0;
    memcpy(f.payload, "file:///tmp/second\r\n", f.payload_len);
    (void)send_offer(false, true, uri, 1);
    wait_actions(WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY);
    close(f.stalled_write);
    f.stalled_write = -1;
    send_drop();
    wait_received(3);
    n = take_until(out, sizeof(out));
    assert(n == (int64_t)f.payload_len && !memcmp(out, f.payload, (size_t)n));
    for (unsigned i = 0; i < 100 && f.finishes < 2; ++i) {
        pump();
    }
    assert(f.finishes == 2 && f.destroys == 4);
    printf("OK LI-2 leave antes y después de drop; segundo drop reemplaza lectura\n");
    disconnect_fixture(false);
}

static void test_limits_and_timeout(void) {
    static const char *const uri[] = {"text/uri-list"};
    connect_client();
    memset(f.payload, 'u', LIST_CAP);
    f.payload_len = LIST_CAP;
    f.payload_pos = 0;
    (void)send_offer(false, true, uri, 1);
    wait_actions(WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY);
    send_drop();
    wait_received(1);
    for (unsigned i = 0; i < 10000 && f.pending_write >= 0; ++i) {
        pump();
    }
    assert(f.pending_write == -1);
    for (unsigned i = 0; i < 10000; ++i) {
        pump();
        uint8_t out[1];
        assert(aesy_drop_take(out, sizeof(out)) == 0);
    }
    f.payload_len = SIZE_MAX;
    f.payload_pos = 0;
    (void)send_offer(false, true, uri, 1);
    wait_actions(WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY);
    send_drop();
    wait_received(2);
    (void)aesy_drop_dispatch();
    struct timespec start;
    struct timespec end;
    assert(clock_gettime(CLOCK_MONOTONIC, &start) == 0);
    struct pollfd p = {aesy_drop_fd(), POLLIN, 0};
    assert(poll(&p, 1, 2200) == 1);
    assert(aesy_drop_dispatch() == 1);
    assert(clock_gettime(CLOCK_MONOTONIC, &end) == 0);
    int64_t elapsed =
        (int64_t)(end.tv_sec - start.tv_sec) * 1000 + (end.tv_nsec - start.tv_nsec) / 1000000;
    assert(elapsed >= 1850 && elapsed < 3000);
    assert(aesy_drop_take(f.payload, sizeof(f.payload)) == 0);
    assert(f.finishes == 0);
    printf("OK LI-1 lista sobre 1 MiB se descarta; LI-2 emisor detenido vence en 2 s\n");
    disconnect_fixture(false);
}

static void test_disconnect_during_read(void) {
    static const char *const uri[] = {"text/uri-list"};
    connect_client();
    f.payload_len = SIZE_MAX;
    (void)send_offer(false, true, uri, 1);
    wait_actions(WL_DATA_DEVICE_MANAGER_DND_ACTION_COPY);
    send_drop();
    wait_received(1);
    assert(f.stalled_write >= 0);
    wl_data_device_release(f.device);
    f.device = NULL;
    pump();
    assert(f.device_releases == 1);
    static const char bytes[] = "file:///tmp/window-closed\r\n";
    assert(write(f.stalled_write, bytes, sizeof(bytes) - 1) == (ssize_t)(sizeof(bytes) - 1));
    close(f.stalled_write);
    f.stalled_write = -1;
    uint8_t out[64];
    int64_t n = take_until(out, sizeof(out));
    assert(n == (int64_t)(sizeof(bytes) - 1));
    assert(!memcmp(out, bytes, (size_t)n));
    for (unsigned i = 0; i < 100 && (!f.finishes || !f.destroys); ++i) {
        pump();
    }
    assert(f.finishes == 1 && f.destroys == 1);
    printf("OK LO-2 wl_data_device release durante lectura no deja uso posterior\n");
    disconnect_fixture(false);
}

static void test_other_proxy(void) {
    connect_client();
    pump();
    assert(f.seat_events == 1);
    struct wl_data_device *old = f.device;
    f.device = wl_data_device_manager_get_data_device(f.manager, f.seat);
    assert(f.device);
    assert(wl_data_device_add_listener(f.device, &ui_device_listener, NULL) == 0);
    for (unsigned i = 0; i < 100 && f.device_creates < 2; ++i) {
        pump();
    }
    assert(f.device_creates == 2);
    wl_data_device_release(old);
    pump();
    printf("OK LO-2 wl_seat pasa derecho; wl_data_device nuevo reemplaza ranura\n");
    disconnect_fixture(true);
}

int main(void) {
    setbuf(stdout, NULL);
    test_uri_drop();
    test_no_uri();
    test_clipboard();
    test_leave_and_two_drops();
    test_limits_and_timeout();
    test_disconnect_during_read();
    test_other_proxy();
    return 0;
}
