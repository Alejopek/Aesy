#ifndef AESY_DROP_H
#define AESY_DROP_H
#include <stddef.h>
#include <stdint.h>

/* Epoll prestado para poll(POLLIN). Se crea en el primer uso; negativo si falla. */
int32_t aesy_drop_fd(void);
/* Nunca espera. Devuelve 1 si cambió el estado y 0 si no. */
int32_t aesy_drop_dispatch(void);
/* 1 mientras hay una oferta URI sobre la ventana. */
int32_t aesy_drop_hover(void);
/* Lista text/uri-list completa una sola vez; 0 si no hay y -1 si cap no alcanza. */
int64_t aesy_drop_take(uint8_t *out, size_t cap);
#endif
