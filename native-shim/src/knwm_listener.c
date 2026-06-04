#include "knwm_listener.h"

#include <cairo/cairo.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stddef.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>
#include <pango/pangocairo.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <xkbcommon/xkbcommon.h>
#include <drm_fourcc.h>
#include <wlr/interfaces/wlr_buffer.h>
#include <wlr/types/wlr_buffer.h>
#include <wlr/types/wlr_keyboard.h>
#include <wlr/types/wlr_scene.h>
#include <wlr/types/wlr_xdg_toplevel_icon_v1.h>

struct knwm_titlebar_buffer {
    struct wlr_buffer base;
    unsigned char *data;
    int stride;
};

static struct knwm_titlebar_buffer *titlebar_from_buffer(struct wlr_buffer *buffer) {
    return (struct knwm_titlebar_buffer *)buffer;
}

static bool titlebar_buffer_get_shm(
    struct wlr_buffer *buffer,
    struct wlr_shm_attributes *attribs
) {
    struct knwm_titlebar_buffer *titlebar = titlebar_from_buffer(buffer);
    if (titlebar == NULL || attribs == NULL || titlebar->data == NULL) {
        return false;
    }

    attribs->fd = -1;
    attribs->format = DRM_FORMAT_ARGB8888;
    attribs->width = buffer->width;
    attribs->height = buffer->height;
    attribs->stride = titlebar->stride;
    attribs->offset = 0;
    return true;
}

static bool titlebar_buffer_begin_data_ptr_access(
    struct wlr_buffer *buffer,
    uint32_t flags,
    void **data,
    uint32_t *format,
    size_t *stride
) {
    struct knwm_titlebar_buffer *titlebar = titlebar_from_buffer(buffer);
    if (titlebar == NULL || data == NULL || format == NULL || stride == NULL ||
        titlebar->data == NULL || (flags & WLR_BUFFER_DATA_PTR_ACCESS_WRITE) != 0) {
        return false;
    }

    *data = titlebar->data;
    *format = DRM_FORMAT_ARGB8888;
    *stride = (size_t)titlebar->stride;
    return true;
}

static void titlebar_buffer_end_data_ptr_access(struct wlr_buffer *buffer) {
    (void)buffer;
}

static void titlebar_buffer_destroy(struct wlr_buffer *buffer) {
    struct knwm_titlebar_buffer *titlebar = titlebar_from_buffer(buffer);
    if (titlebar != NULL) {
        free(titlebar->data);
        free(titlebar);
    }
}

static const struct wlr_buffer_impl titlebar_buffer_impl = {
    .get_shm = titlebar_buffer_get_shm,
    .begin_data_ptr_access = titlebar_buffer_begin_data_ptr_access,
    .end_data_ptr_access = titlebar_buffer_end_data_ptr_access,
    .destroy = titlebar_buffer_destroy,
};

static void cairo_set_rgba255(cairo_t *cairo, double r, double g, double b, double a) {
    cairo_set_source_rgba(cairo, r / 255.0, g / 255.0, b / 255.0, a / 255.0);
}

static void draw_button_icon(cairo_t *cairo, int x, int y, int size, char icon) {
    const double center_x = x + size / 2.0;
    const double center_y = y + size / 2.0;

    cairo_set_line_width(cairo, 1.6);
    cairo_set_rgba255(cairo, 230, 233, 237, 255);

    if (icon == 'x') {
        cairo_move_to(cairo, center_x - 4.0, center_y - 4.0);
        cairo_line_to(cairo, center_x + 4.0, center_y + 4.0);
        cairo_move_to(cairo, center_x + 4.0, center_y - 4.0);
        cairo_line_to(cairo, center_x - 4.0, center_y + 4.0);
        cairo_stroke(cairo);
    } else if (icon == '+') {
        cairo_rectangle(cairo, center_x - 4.0, center_y - 4.0, 8.0, 8.0);
        cairo_stroke(cairo);
    } else {
        cairo_move_to(cairo, center_x - 5.0, center_y + 3.0);
        cairo_line_to(cairo, center_x + 5.0, center_y + 3.0);
        cairo_stroke(cairo);
    }
}

static void draw_titlebar_button(
    cairo_t *cairo,
    int x,
    int y,
    int size,
    char icon,
    int close
) {
    if (close) {
        cairo_set_rgba255(cairo, 190, 72, 72, 255);
    } else {
        cairo_set_rgba255(cairo, 52, 58, 65, 255);
    }
    cairo_arc(cairo, x + size / 2.0, y + size / 2.0, size / 2.0, 0.0, 6.283185307179586);
    cairo_fill(cairo);
    draw_button_icon(cairo, x, y, size, icon);
}

static void draw_title_text(
    cairo_t *cairo,
    const char *title,
    int x,
    int y,
    int width,
    int height
) {
    if (width <= 0) {
        return;
    }

    PangoLayout *layout = pango_cairo_create_layout(cairo);
    if (layout == NULL) {
        return;
    }

    PangoFontDescription *font = pango_font_description_from_string("Sans 10");
    pango_layout_set_font_description(layout, font);
    pango_layout_set_text(layout, title != NULL && title[0] != '\0' ? title : "Untitled", -1);
    pango_layout_set_width(layout, width * PANGO_SCALE);
    pango_layout_set_ellipsize(layout, PANGO_ELLIPSIZE_END);
    pango_layout_set_single_paragraph_mode(layout, TRUE);

    int text_width = 0;
    int text_height = 0;
    pango_layout_get_pixel_size(layout, &text_width, &text_height);
    cairo_set_rgba255(cairo, 230, 233, 237, 255);
    cairo_move_to(cairo, x, y + (height - text_height) / 2.0);
    pango_cairo_show_layout(cairo, layout);

    pango_font_description_free(font);
    g_object_unref(layout);
}

static void draw_app_icon(cairo_t *cairo, const char *app_id, int x, int y, int size) {
    cairo_set_rgba255(cairo, 33, 150, 243, 255);
    cairo_arc(cairo, x + size / 2.0, y + size / 2.0, size / 2.0, 0.0, 6.283185307179586);
    cairo_fill(cairo);

    char label[2] = { '?', '\0' };
    if (app_id != NULL && app_id[0] != '\0') {
        label[0] = app_id[0];
        if (label[0] >= 'a' && label[0] <= 'z') {
            label[0] = (char)(label[0] - ('a' - 'A'));
        }
    }

    PangoLayout *layout = pango_cairo_create_layout(cairo);
    if (layout == NULL) {
        return;
    }
    PangoFontDescription *font = pango_font_description_from_string("Sans Bold 9");
    pango_layout_set_font_description(layout, font);
    pango_layout_set_text(layout, label, -1);

    int text_width = 0;
    int text_height = 0;
    pango_layout_get_pixel_size(layout, &text_width, &text_height);
    cairo_set_rgba255(cairo, 255, 255, 255, 255);
    cairo_move_to(
        cairo,
        x + (size - text_width) / 2.0,
        y + (size - text_height) / 2.0
    );
    pango_cairo_show_layout(cairo, layout);

    pango_font_description_free(font);
    g_object_unref(layout);
}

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

static int knwm_set_cloexec(int fd) {
    int flags = fcntl(fd, F_GETFD, 0);
    if (flags < 0) {
        return 0;
    }
    return fcntl(fd, F_SETFD, flags | FD_CLOEXEC) == 0;
}

static int knwm_set_nonblock(int fd) {
    int flags = fcntl(fd, F_GETFL, 0);
    if (flags < 0) {
        return 0;
    }
    return fcntl(fd, F_SETFL, flags | O_NONBLOCK) == 0;
}

static int knwm_sockaddr_un(const char *path, struct sockaddr_un *addr, socklen_t *length) {
    if (path == NULL || path[0] == '\0') {
        errno = EINVAL;
        return 0;
    }

    memset(addr, 0, sizeof(*addr));
    addr->sun_family = AF_UNIX;

    size_t path_length = strlen(path);
    if (path_length >= sizeof(addr->sun_path)) {
        errno = ENAMETOOLONG;
        return 0;
    }

    memcpy(addr->sun_path, path, path_length + 1);
    *length = (socklen_t)(offsetof(struct sockaddr_un, sun_path) + path_length + 1);
    return 1;
}

int knwm_ipc_bind(const char *path) {
    struct sockaddr_un addr;
    socklen_t length = 0;
    if (!knwm_sockaddr_un(path, &addr, &length)) {
        return -1;
    }

    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) {
        return -1;
    }

    if (!knwm_set_cloexec(fd) || !knwm_set_nonblock(fd)) {
        close(fd);
        return -1;
    }

    unlink(path);
    if (bind(fd, (struct sockaddr *)&addr, length) < 0) {
        close(fd);
        return -1;
    }

    if (listen(fd, 16) < 0) {
        close(fd);
        unlink(path);
        return -1;
    }

    return fd;
}

int knwm_ipc_accept(int fd) {
    int client_fd = accept(fd, NULL, NULL);
    if (client_fd < 0) {
        return -1;
    }

    if (!knwm_set_cloexec(client_fd) || !knwm_set_nonblock(client_fd)) {
        close(client_fd);
        return -1;
    }

    return client_fd;
}

int knwm_ipc_connect(const char *path) {
    struct sockaddr_un addr;
    socklen_t length = 0;
    if (!knwm_sockaddr_un(path, &addr, &length)) {
        return -1;
    }

    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) {
        return -1;
    }

    if (!knwm_set_cloexec(fd)) {
        close(fd);
        return -1;
    }

    if (connect(fd, (struct sockaddr *)&addr, length) < 0) {
        close(fd);
        return -1;
    }

    return fd;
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

struct knwm_titlebar_buffer *knwm_titlebar_buffer_create(void) {
    struct knwm_titlebar_buffer *titlebar = calloc(1, sizeof(struct knwm_titlebar_buffer));
    if (titlebar == NULL) {
        return NULL;
    }

    wlr_buffer_init(&titlebar->base, &titlebar_buffer_impl, 1, 1);
    return titlebar;
}

int knwm_titlebar_buffer_update(
    struct knwm_titlebar_buffer *titlebar,
    int width,
    int height,
    const char *title,
    const char *app_id,
    int focused
) {
    if (titlebar == NULL || width <= 0 || height <= 0) {
        return 0;
    }

    int stride = cairo_format_stride_for_width(CAIRO_FORMAT_ARGB32, width);
    if (stride <= 0) {
        return 0;
    }

    size_t data_size = (size_t)stride * (size_t)height;
    unsigned char *data = realloc(titlebar->data, data_size);
    if (data == NULL) {
        return 0;
    }

    titlebar->data = data;
    titlebar->stride = stride;
    memset(titlebar->data, 0, data_size);
    titlebar->base.width = width;
    titlebar->base.height = height;

    cairo_surface_t *surface = cairo_image_surface_create_for_data(
        titlebar->data,
        CAIRO_FORMAT_ARGB32,
        width,
        height,
        stride
    );
    if (surface == NULL || cairo_surface_status(surface) != CAIRO_STATUS_SUCCESS) {
        if (surface != NULL) {
            cairo_surface_destroy(surface);
        }
        return 0;
    }

    cairo_t *cairo = cairo_create(surface);
    if (cairo == NULL || cairo_status(cairo) != CAIRO_STATUS_SUCCESS) {
        if (cairo != NULL) {
            cairo_destroy(cairo);
        }
        cairo_surface_destroy(surface);
        return 0;
    }

    if (focused) {
        cairo_set_rgba255(cairo, 26, 30, 36, 255);
    } else {
        cairo_set_rgba255(cairo, 20, 23, 28, 255);
    }
    cairo_rectangle(cairo, 0, 0, width, height);
    cairo_fill(cairo);

    cairo_set_rgba255(cairo, 55, 61, 70, 255);
    cairo_rectangle(cairo, 0, height - 1, width, 1);
    cairo_fill(cairo);

    const int icon_size = 18;
    const int button_size = 18;
    const int padding = 8;
    const int gap = 8;
    const int icon_y = (height - icon_size) / 2;
    const int button_y = (height - button_size) / 2;

    draw_app_icon(cairo, app_id, padding, icon_y, icon_size);

    int close_x = width - padding - button_size;
    int max_x = close_x - gap - button_size;
    int min_x = max_x - gap - button_size;
    if (min_x > padding + icon_size + gap) {
        draw_titlebar_button(cairo, min_x, button_y, button_size, '-', 0);
        draw_titlebar_button(cairo, max_x, button_y, button_size, '+', 0);
        draw_titlebar_button(cairo, close_x, button_y, button_size, 'x', 1);
    }

    int title_x = padding + icon_size + gap;
    int title_width = min_x - gap - title_x;
    if (title_width <= 0) {
        title_width = width - title_x - padding;
    }
    draw_title_text(cairo, title, title_x, 0, title_width, height);

    cairo_destroy(cairo);
    cairo_surface_mark_dirty(surface);
    cairo_surface_destroy(surface);
    return 1;
}

struct wlr_buffer *knwm_titlebar_buffer_get(struct knwm_titlebar_buffer *titlebar) {
    if (titlebar == NULL) {
        return NULL;
    }

    return &titlebar->base;
}

void knwm_titlebar_buffer_destroy(struct knwm_titlebar_buffer *titlebar) {
    if (titlebar != NULL) {
        wlr_buffer_drop(&titlebar->base);
    }
}

struct wlr_buffer *knwm_xdg_toplevel_icon_first_buffer(void *icon_ptr) {
    struct wlr_xdg_toplevel_icon_v1 *icon = icon_ptr;
    if (icon == NULL || wl_list_empty(&icon->buffers)) {
        return NULL;
    }

    struct wlr_xdg_toplevel_icon_v1_buffer *buffer =
        wl_container_of(icon->buffers.next, buffer, link);
    return buffer->buffer;
}
