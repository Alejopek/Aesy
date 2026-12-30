/* TLS mutuo sobre OpenSSL 3, sin sockets: los bytes cifrados entran y salen por memoria.
 *
 * El shim no decide en quién se confía. Informa el certificado del otro lado y, si se le pasa uno
 * fijado, exige que sea idéntico. La clave privada nunca sale de acá.
 *
 * Los punteros son prestados durante la llamada. Un objeto no se usa desde dos hilos a la vez.
 * Las funciones que devuelven int64_t dan bytes escritos o un AESY_E_* negativo. */
#ifndef AESY_TLS_H
#define AESY_TLS_H

#include <stddef.h>
#include <stdint.h>

#define AESY_OK 0
#define AESY_WANT_INPUT 1 /* faltan bytes del otro lado */

#define AESY_E_ARG (-1)       /* argumento inválido */
#define AESY_E_IO (-2)        /* archivo ilegible, o permisos más abiertos que 0600 */
#define AESY_E_CRYPTO (-3)    /* falló OpenSSL */
#define AESY_E_PROTOCOL (-4)  /* el otro lado rompió TLS; la sesión queda inutilizable */
#define AESY_E_PIN (-5)       /* el certificado no es el fijado */
#define AESY_E_CLOSED (-6)    /* cierre TLS ordenado */
#define AESY_E_SPACE (-7)     /* el buffer de salida no alcanza; no se escribió nada */
#define AESY_E_STATE (-8)     /* llamada fuera de orden */

#define AESY_ROLE_CLIENT 0
#define AESY_ROLE_SERVER 1

typedef struct aesy_identity aesy_identity;
typedef struct aesy_tls aesy_tls;

/* Abre la identidad guardada en `path` (PEM con clave y certificado) o la crea si no existe, con
 * CN = `device_id`, EC P-256 y archivo 0600 creado de forma exclusiva y atómica. No sigue enlaces
 * simbólicos. Falla si el CN guardado difiere. NULL si falla, con el motivo en `*error`. */
aesy_identity *aesy_identity_open(const uint8_t *path, size_t path_len, const uint8_t *device_id,
                                  size_t device_id_len, int32_t *error);
void aesy_identity_free(aesy_identity *identity);

/* Certificado propio en DER. */
int64_t aesy_identity_cert(const aesy_identity *identity, uint8_t *out, size_t cap);

/* Crea una sesión. `pinned` es el certificado DER exigido; con `pinned_len` 0 se acepta cualquiera
 * y quien llama decide. En los dos casos el otro lado tiene que presentar uno y probar su clave. */
aesy_tls *aesy_tls_new(const aesy_identity *identity, int32_t role, const uint8_t *pinned,
                       size_t pinned_len, int32_t *error);
void aesy_tls_free(aesy_tls *tls);

/* Entrega bytes cifrados recibidos. Los acepta todos o ninguno: AESY_E_SPACE si ya hay más de
 * 256 KiB sin procesar. */
int32_t aesy_tls_feed(aesy_tls *tls, const uint8_t *in, size_t len);

/* Saca bytes cifrados para enviar. 0 si no hay. Llamar después de cada operación, también tras un
 * error, para poder mandar la alerta. */
int64_t aesy_tls_drain(aesy_tls *tls, uint8_t *out, size_t cap);

/* AESY_OK cuando terminó, AESY_WANT_INPUT si falta, o un error. */
int32_t aesy_tls_handshake(aesy_tls *tls);

/* Texto en claro. `read` da 0 si faltan bytes y AESY_E_CLOSED tras el cierre ordenado.
 * `write` acepta todo o falla; como máximo 1 MiB por llamada. */
int64_t aesy_tls_read(aesy_tls *tls, uint8_t *out, size_t cap);
int64_t aesy_tls_write(aesy_tls *tls, const uint8_t *in, size_t len);

/* Inicia el cierre ordenado. Después hay que vaciar con `drain`. */
int32_t aesy_tls_close(aesy_tls *tls);

/* Certificado del otro lado en DER, válido recién terminado el saludo. */
int64_t aesy_tls_peer_cert(const aesy_tls *tls, uint8_t *out, size_t cap);

/* Datos de un certificado DER: el CN del sujeto y la clave pública (SubjectPublicKeyInfo).
 * Fallan si hay bytes de más, si hay más de un CN o si el CN contiene NUL. */
int64_t aesy_cert_cn(const uint8_t *der, size_t len, uint8_t *out, size_t cap);
int64_t aesy_cert_spki(const uint8_t *der, size_t len, uint8_t *out, size_t cap);

/* SHA-256 y bytes aleatorios de OpenSSL, para no usar la criptografía sin auditar de Blood. */
int32_t aesy_sha256(const uint8_t *in, size_t len, uint8_t *out, size_t out_len); /* out_len == 32 */
int32_t aesy_random(uint8_t *out, size_t len);

/* SHA-256 por partes, para archivos. `finish` escribe 32 bytes y lo deja listo para empezar de nuevo. */
typedef struct evp_md_ctx_st aesy_digest;
aesy_digest *aesy_digest_new(void);
void aesy_digest_free(aesy_digest *digest);
int32_t aesy_digest_add(aesy_digest *digest, const uint8_t *in, size_t len);
int32_t aesy_digest_finish(aesy_digest *digest, uint8_t *out, size_t out_len);

#endif
