/* Wayland para Linux. Una conexión por objeto, uso serial. Los punteros de datos son
 * prestados durante la llamada. Los permisos se verifican en core antes de llamar.
 * Salvo open, las operaciones no esperan al compositor ni a otras aplicaciones. */
#ifndef AESY_WAYLAND_H
#define AESY_WAYLAND_H

#include <stddef.h>
#include <stdint.h>

typedef struct aesy_wl aesy_wl;

#define AESY_WL_POINTER 1
#define AESY_WL_KEYBOARD 2
#define AESY_WL_CLIPBOARD 4

#define AESY_WL_SHIFT 1
#define AESY_WL_CTRL 2
#define AESY_WL_ALT 4
#define AESY_WL_META 8

#define AESY_WL_E_ARG (-1)       /* argumento, UTF-8 o tamaño inválido */
#define AESY_WL_E_UNSUPPORTED (-2)
#define AESY_WL_E_IO (-3)        /* recurso local no disponible */
#define AESY_WL_E_CLOSED (-4)    /* descartar la conexión */
#define AESY_WL_E_SPACE (-5)     /* reintentar con más espacio */
#define AESY_WL_E_BUSY (-6)      /* no se inició la operación, esperar a dispatch */

#define AESY_WL_CLIP_MAX 1048576
#define AESY_WL_TYPE_MAX 4096

/* Usa WAYLAND_DISPLAY y el primer asiento. NULL si falla, con el motivo en *error. */
aesy_wl *aesy_wl_open(int32_t *error);
void aesy_wl_close(aesy_wl *);
int32_t aesy_wl_features(const aesy_wl *);

/* Descriptor prestado para poll(POLLIN). Tras cada aviso llamar a dispatch y consultar
 * clipboard. Si dispatch falla, cerrar el objeto. Una operación aceptada (0) puede
 * quedar en cola hasta el próximo dispatch. */
int32_t aesy_wl_fd(const aesy_wl *);
int32_t aesy_wl_dispatch(aesy_wl *);

/* Desplazamientos relativos en unidades de Wayland (24.8). Botones BTN_MOUSE a BTN_TASK,
 * pressed 0 o 1. Cada llamada termina en frame. */
int32_t aesy_wl_move(aesy_wl *, double dx, double dy);
int32_t aesy_wl_scroll(aesy_wl *, double dx, double dy);
int32_t aesy_wl_button(aesy_wl *, uint32_t evdev_button, int32_t pressed);

/* Pulsa y suelta. mods agrega modificadores a los que pide el texto en US.
 * type admite hasta AESY_WL_TYPE_MAX bytes UTF-8 por llamada. De los controles C0
 * admite BS, Tab, LF, CR y Esc. LF y CR pulsan Enter. Una falla de E/S puede haber
 * enviado un prefijo del texto. key admite evdev 1..199. Se reservan 200..247
 * para Unicode y se excluyen los códigos que exceden el rango de X11. */
int32_t aesy_wl_key(aesy_wl *, uint32_t evdev_code, uint32_t mods);
int32_t aesy_wl_type(aesy_wl *, const uint8_t *utf8, size_t len, uint32_t mods);

/* Último texto nuevo, UTF-8 sin NUL. Devuelve bytes copiados, 0 sin texto nuevo
 * (incluye selección vacía) o E_SPACE sin consumirlo. Máximo AESY_WL_CLIP_MAX
 * bytes por sentido. set_clipboard copia el texto y reemplaza la selección. */
int64_t aesy_wl_clipboard(aesy_wl *, uint8_t *out, size_t cap);
int32_t aesy_wl_set_clipboard(aesy_wl *, const uint8_t *utf8, size_t len);

#endif
