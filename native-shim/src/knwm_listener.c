#include "knwm_listener.h"

#include <dlfcn.h>
#include <stdlib.h>
#include <stddef.h>
#include <xkbcommon/xkbcommon.h>
#include <wlr/types/wlr_keyboard.h>
#include <wlr/types/wlr_scene.h>

static void knwm_listener_dispatch(struct wl_listener *listener, void *data) {
    struct knwm_listener *knwm =
        (struct knwm_listener *)((char *)listener - offsetof(struct knwm_listener, listener));

    if (knwm->notify != NULL) {
        knwm->notify(listener, data, knwm->userdata);
    }
}

struct knwm_listener *knwm_listener_create(void *userdata, knwm_notify_func notify) {
    struct knwm_listener *listener = calloc(1, sizeof(struct knwm_listener));
    if (listener == NULL) {
        return NULL;
    }

    listener->userdata = userdata;
    listener->notify = notify;
    listener->listener.notify = knwm_listener_dispatch;

    return listener;
}

void knwm_listener_add(struct wl_signal *signal, struct knwm_listener *listener) {
    wl_signal_add(signal, &listener->listener);
}

void knwm_listener_remove(struct knwm_listener *listener) {
    wl_list_remove(&listener->listener.link);
}

void knwm_listener_destroy(struct knwm_listener *listener) {
    free(listener);
}

struct knwm_fd_event_source {
    struct wl_event_source *source;
    void *userdata;
    knwm_fd_event_func notify;
};

static int knwm_fd_event_dispatch(int fd, uint32_t mask, void *data) {
    struct knwm_fd_event_source *event = data;
    if (event != NULL && event->notify != NULL) {
        event->notify(fd, mask, event->userdata);
    }
    return 0;
}

struct knwm_fd_event_source *knwm_event_loop_add_fd(
    struct wl_event_loop *loop,
    int fd,
    uint32_t mask,
    void *userdata,
    knwm_fd_event_func notify
) {
    struct knwm_fd_event_source *event = calloc(1, sizeof(struct knwm_fd_event_source));
    if (event == NULL) {
        return NULL;
    }

    event->userdata = userdata;
    event->notify = notify;

    event->source = wl_event_loop_add_fd(loop, fd, mask, knwm_fd_event_dispatch, event);
    if (event->source == NULL) {
        free(event);
        return NULL;
    }

    return event;
}

void knwm_fd_event_source_destroy(struct knwm_fd_event_source *source) {
    if (source != NULL) {
        if (source->source != NULL) {
            wl_event_source_remove(source->source);
            source->source = NULL;
        }
        free(source);
    }
}

int knwm_keyboard_set_default_keymap(struct wlr_keyboard *keyboard) {
    if (keyboard == NULL) {
        return 0;
    }

    void *xkb = dlopen("libxkbcommon.so.0", RTLD_LAZY | RTLD_LOCAL);
    if (xkb == NULL) {
        return 0;
    }

    struct xkb_context *(*context_new)(enum xkb_context_flags) =
        dlsym(xkb, "xkb_context_new");
    void (*context_unref)(struct xkb_context *) =
        dlsym(xkb, "xkb_context_unref");
    struct xkb_keymap *(*keymap_new_from_names)(
        struct xkb_context *,
        const struct xkb_rule_names *,
        enum xkb_keymap_compile_flags
    ) = dlsym(xkb, "xkb_keymap_new_from_names");
    void (*keymap_unref)(struct xkb_keymap *) =
        dlsym(xkb, "xkb_keymap_unref");

    if (context_new == NULL || context_unref == NULL ||
        keymap_new_from_names == NULL || keymap_unref == NULL) {
        dlclose(xkb);
        return 0;
    }

    int ok = 0;
    struct xkb_context *context = context_new(XKB_CONTEXT_NO_FLAGS);
    if (context != NULL) {
        struct xkb_keymap *keymap =
            keymap_new_from_names(context, NULL, XKB_KEYMAP_COMPILE_NO_FLAGS);
        if (keymap != NULL) {
            ok = wlr_keyboard_set_keymap(keyboard, keymap);
            keymap_unref(keymap);
        }
        context_unref(context);
    }

    dlclose(xkb);
    return ok;
}

int knwm_scene_surface_at(
    struct wlr_scene *scene,
    double lx,
    double ly,
    struct knwm_scene_surface_at_result *result
) {
    if (scene == NULL || result == NULL) {
        return 0;
    }

    double sx = 0.0;
    double sy = 0.0;
    struct wlr_scene_node *node =
        wlr_scene_node_at(&scene->tree.node, lx, ly, &sx, &sy);
    if (node == NULL || node->type != WLR_SCENE_NODE_BUFFER) {
        return 0;
    }

    struct wlr_scene_buffer *buffer = wlr_scene_buffer_from_node(node);
    struct wlr_scene_surface *scene_surface =
        wlr_scene_surface_try_from_buffer(buffer);
    if (scene_surface == NULL || scene_surface->surface == NULL) {
        return 0;
    }

    result->surface = scene_surface->surface;
    result->sx = sx;
    result->sy = sy;
    return 1;
}
