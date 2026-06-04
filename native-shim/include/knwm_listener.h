#pragma once

#include <wayland-server-core.h>

struct wlr_keyboard;
struct wlr_buffer;
struct wlr_scene;
struct wlr_surface;

struct knwm_scene_surface_at_result {
    struct wlr_surface *surface;
    double sx;
    double sy;
};

typedef void (*knwm_notify_func)(struct wl_listener *listener, void *data, void *userdata);
typedef void (*knwm_fd_event_func)(int fd, uint32_t mask, void *userdata);

struct knwm_listener {
    struct wl_listener listener;
    void *userdata;
    knwm_notify_func notify;
};

struct knwm_fd_event_source;

struct knwm_listener *knwm_listener_create(void *userdata, knwm_notify_func notify);
void knwm_listener_add(struct wl_signal *signal, struct knwm_listener *listener);
void knwm_listener_remove(struct knwm_listener *listener);
void knwm_listener_destroy(struct knwm_listener *listener);

struct knwm_fd_event_source *knwm_event_loop_add_fd(
    struct wl_event_loop *loop,
    int fd,
    uint32_t mask,
    void *userdata,
    knwm_fd_event_func notify
);
void knwm_fd_event_source_destroy(struct knwm_fd_event_source *source);

int knwm_ipc_bind(const char *path);
int knwm_ipc_accept(int fd);
int knwm_ipc_connect(const char *path);

int knwm_keyboard_set_default_keymap(struct wlr_keyboard *keyboard);
int knwm_scene_surface_at(
    struct wlr_scene *scene,
    double lx,
    double ly,
    struct knwm_scene_surface_at_result *result
);

struct knwm_titlebar_buffer;

struct knwm_titlebar_buffer *knwm_titlebar_buffer_create(void);
int knwm_titlebar_buffer_update(
    struct knwm_titlebar_buffer *titlebar,
    int width,
    int height,
    const char *title,
    const char *app_id,
    int focused
);
struct wlr_buffer *knwm_titlebar_buffer_get(struct knwm_titlebar_buffer *titlebar);
void knwm_titlebar_buffer_destroy(struct knwm_titlebar_buffer *titlebar);
struct wlr_buffer *knwm_xdg_toplevel_icon_first_buffer(void *icon);
