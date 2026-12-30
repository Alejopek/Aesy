#define _GNU_SOURCE
#include "aesy_tls.h"

#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <linux/openat2.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#include <openssl/err.h>
#include <openssl/pem.h>
#include <openssl/rand.h>
#include <openssl/ssl.h>

/* Son de OpenSSL 3.2. Compilado con una anterior, el programa igual corre sobre una nueva, que comprime el certificado, y
 * `check_wire` no lo reconocería. Las viejas ignoran estos bits. */
#ifndef SSL_OP_NO_TX_CERTIFICATE_COMPRESSION
#define SSL_OP_NO_TX_CERTIFICATE_COMPRESSION ((uint64_t)1 << 32)
#define SSL_OP_NO_RX_CERTIFICATE_COMPRESSION ((uint64_t)1 << 33)
#endif

enum { MAX_CERT = 100 * 1024, INPUT_LIMIT = 256 * 1024, MAX_WRITE = 1024 * 1024 };

struct aesy_identity {
    EVP_PKEY *key;
    X509 *cert;
};

struct aesy_tls {
    SSL *ssl;
    uint8_t *pin;
    size_t pin_len;
    bool wire_match;
    bool verified;
    bool ready;
    int32_t failure;
};

int32_t aesy_sha256(const uint8_t *in, size_t len, uint8_t *out, size_t out_len) {
    if ((!in && len) || len > INT_MAX || !out || out_len != 32)
        return AESY_E_ARG;
    return EVP_Digest(in, len, out, NULL, EVP_sha256(), NULL) == 1 ? AESY_OK : AESY_E_CRYPTO;
}

aesy_digest *aesy_digest_new(void) {
    EVP_MD_CTX *digest = EVP_MD_CTX_new();
    if (digest && EVP_DigestInit_ex(digest, EVP_sha256(), NULL) == 1)
        return digest;
    EVP_MD_CTX_free(digest);
    return NULL;
}

void aesy_digest_free(aesy_digest *digest) { EVP_MD_CTX_free(digest); }

int32_t aesy_digest_add(aesy_digest *digest, const uint8_t *in, size_t len) {
    if (!digest || (!in && len))
        return AESY_E_ARG;
    return EVP_DigestUpdate(digest, in, len) == 1 ? AESY_OK : AESY_E_CRYPTO;
}

int32_t aesy_digest_finish(aesy_digest *digest, uint8_t *out, size_t out_len) {
    if (!digest || !out || out_len != 32)
        return AESY_E_ARG;
    bool ok = EVP_DigestFinal_ex(digest, out, NULL) == 1 &&
              EVP_DigestInit_ex(digest, EVP_sha256(), NULL) == 1;
    return ok ? AESY_OK : AESY_E_CRYPTO;
}

int32_t aesy_random(uint8_t *out, size_t len) {
    if ((!out && len) || len > INT_MAX)
        return AESY_E_ARG;
    return !len || RAND_bytes(out, (int)len) == 1 ? AESY_OK : AESY_E_CRYPTO;
}

static int64_t encode(X509 *cert, bool spki, uint8_t *out, size_t cap) {
    uint8_t *der = NULL;
    int n = spki ? i2d_X509_PUBKEY(X509_get_X509_PUBKEY(cert), &der) : i2d_X509(cert, &der);
    if (n <= 0)
        return AESY_E_CRYPTO;
    if ((size_t)n > cap)
        n = AESY_E_SPACE;
    else if (!out)
        n = AESY_E_ARG;
    else
        memcpy(out, der, (size_t)n);
    OPENSSL_free(der);
    return n;
}

static int common_name(X509 *cert, uint8_t **utf8) {
    X509_NAME *subject = X509_get_subject_name(cert);
    int i = X509_NAME_get_index_by_NID(subject, NID_commonName, -1);
    if (i < 0 || X509_NAME_get_index_by_NID(subject, NID_commonName, i) >= 0)
        return -1;
    ASN1_STRING *cn = X509_NAME_ENTRY_get_data(X509_NAME_get_entry(subject, i));
    int n = ASN1_STRING_to_UTF8(utf8, cn);
    return n > 0 && !memchr(*utf8, 0, (size_t)n) ? n : -1;
}

static int64_t cert_field(const uint8_t *der, size_t len, uint8_t *out, size_t cap, bool spki) {
    if (!der || !len || len > MAX_CERT || (!out && cap))
        return AESY_E_ARG;
    const uint8_t *p = der;
    X509 *cert = d2i_X509(NULL, &p, (long)len);
    uint8_t *cn = NULL;
    int64_t result = AESY_E_CRYPTO;
    if (cert && p == der + len) {
        int n = common_name(cert, &cn);
        if (n > 0) {
            if (spki)
                result = encode(cert, true, out, cap);
            else if ((size_t)n > cap)
                result = AESY_E_SPACE;
            else {
                memcpy(out, cn, (size_t)n);
                result = n;
            }
        }
    }
    OPENSSL_free(cn);
    X509_free(cert);
    return result;
}

int64_t aesy_cert_cn(const uint8_t *der, size_t len, uint8_t *out, size_t cap) {
    return cert_field(der, len, out, cap, false);
}

int64_t aesy_cert_spki(const uint8_t *der, size_t len, uint8_t *out, size_t cap) {
    return cert_field(der, len, out, cap, true);
}

int64_t aesy_identity_cert(const aesy_identity *id, uint8_t *out, size_t cap) {
    return id ? encode(id->cert, false, out, cap) : AESY_E_ARG;
}

void aesy_identity_free(aesy_identity *id) {
    if (id) {
        EVP_PKEY_free(id->key);
        X509_free(id->cert);
        OPENSSL_clear_free(id, sizeof(*id));
    }
}

static bool valid_id(const uint8_t *name, size_t len) {
    if (!name || len < 32 || len > 38)
        return false;
    for (size_t i = 0; i < len; i++) {
        uint8_t c = name[i];
        if (!(('A' <= c && c <= 'Z') || ('a' <= c && c <= 'z') ||
              ('0' <= c && c <= '9') || c == '_' || c == '-'))
            return false;
    }
    return true;
}

static bool generate(aesy_identity *id, const uint8_t *name, size_t len) {
    uint64_t serial;
    id->key = EVP_EC_gen("prime256v1");
    X509 *x = id->cert = X509_new();
    if (!id->key || !x || RAND_bytes((uint8_t *)&serial, sizeof(serial)) != 1)
        return false;
    X509_NAME *subject = X509_get_subject_name(x);
    return X509_set_version(x, 2) &&
           ASN1_INTEGER_set_uint64(X509_get_serialNumber(x), serial | 1) &&
           /* Un año atrás, como KDE Connect: el otro lado puede tener el reloj atrasado. */
           X509_time_adj_ex(X509_getm_notBefore(x), -365, 0, NULL) &&
           X509_time_adj_ex(X509_getm_notAfter(x), 3650, 0, NULL) &&
           X509_NAME_add_entry_by_NID(subject, NID_commonName, MBSTRING_ASC, name, (int)len, -1, 0) &&
           X509_set_issuer_name(x, subject) && X509_set_pubkey(x, id->key) &&
           X509_sign(x, id->key, EVP_sha256()) > 0;
}

static bool private_file(int fd) {
    struct stat st;
    return fstat(fd, &st) == 0 && S_ISREG(st.st_mode) && st.st_uid == getuid() &&
           (st.st_mode & 07777) == 0600 && st.st_size <= MAX_CERT;
}

static int reject_password(char *buf, int size, int rw, void *arg) {
    (void)buf;
    (void)size;
    (void)rw;
    (void)arg;
    return -1;
}

static int32_t load_identity(int fd, aesy_identity *id, const uint8_t *name, size_t len) {
    if (!private_file(fd))
        return AESY_E_IO;
    uint8_t *pem = OPENSSL_malloc(MAX_CERT + 1);
    if (!pem)
        return AESY_E_CRYPTO;
    size_t used = 0;
    ssize_t count;
    while ((count = read(fd, pem + used, MAX_CERT + 1 - used)) > 0)
        used += (size_t)count;
    if (count < 0 || !used || used > MAX_CERT) {
        OPENSSL_clear_free(pem, MAX_CERT + 1);
        return AESY_E_IO;
    }
    BIO *file = BIO_new_mem_buf(pem, (int)used);
    if (!file) {
        OPENSSL_clear_free(pem, MAX_CERT + 1);
        return AESY_E_CRYPTO;
    }
    id->key = PEM_read_bio_PrivateKey(file, NULL, reject_password, NULL);
    if (BIO_reset(file) == 1)
        id->cert = PEM_read_bio_X509(file, NULL, reject_password, NULL);
    BIO_free(file);
    OPENSSL_clear_free(pem, MAX_CERT + 1);
    char group[64];
    if (!id->cert || !id->key || !EVP_PKEY_is_a(id->key, "EC") ||
        !EVP_PKEY_get_group_name(id->key, group, sizeof(group), NULL) ||
        OBJ_txt2nid(group) != NID_X9_62_prime256v1 ||
        X509_check_private_key(id->cert, id->key) != 1 || X509_verify(id->cert, id->key) != 1)
        return AESY_E_CRYPTO;
    EVP_PKEY_CTX *ctx = EVP_PKEY_CTX_new_from_pkey(NULL, id->key, NULL);
    int valid = ctx ? EVP_PKEY_pairwise_check(ctx) : 0;
    EVP_PKEY_CTX_free(ctx);
    if (valid != 1)
        return AESY_E_CRYPTO;
    uint8_t *cn = NULL;
    int n = common_name(id->cert, &cn);
    bool match = n > 0 && (size_t)n == len && memcmp(cn, name, len) == 0;
    OPENSSL_free(cn);
    return match ? AESY_OK : AESY_E_ARG;
}

static int32_t publish(int dir, const char *file, const aesy_identity *id) {
    uint64_t random;
    if (RAND_bytes((uint8_t *)&random, sizeof(random)) != 1)
        return AESY_E_CRYPTO;
    char tmp[32];
    snprintf(tmp, sizeof(tmp), ".aesy-%016llx", (unsigned long long)random);
    int fd = openat(dir, tmp, O_WRONLY | O_NOFOLLOW | O_CREAT | O_EXCL | O_CLOEXEC, 0600);
    if (fd < 0)
        return AESY_E_IO;
    BIO *bio = BIO_new_fd(fd, BIO_NOCLOSE);
    bool saved = bio && fchmod(fd, 0600) == 0 && private_file(fd) &&
                 PEM_write_bio_X509(bio, id->cert) == 1 &&
                 PEM_write_bio_PrivateKey(bio, id->key, NULL, NULL, 0, NULL, NULL) == 1 &&
                 BIO_flush(bio) == 1 && fsync(fd) == 0;
    BIO_free(bio);
    saved = close(fd) == 0 && saved;
    if (saved && renameat2(dir, tmp, dir, file, RENAME_NOREPLACE) == 0)
        return fsync(dir) == 0 ? AESY_OK : AESY_E_IO;
    bool raced = saved && errno == EEXIST;
    if (unlinkat(dir, tmp, 0) != 0 || !raced)
        return AESY_E_IO;
    return AESY_OK;
}

static int32_t open_identity(int dir, const char *file, const uint8_t *name, size_t len,
                             aesy_identity *id) {
    int flags = O_RDONLY | O_NOCTTY | O_NONBLOCK | O_NOFOLLOW | O_CLOEXEC;
    int fd = openat(dir, file, flags);
    if (fd < 0 && errno == ENOENT) {
        aesy_identity *candidate = OPENSSL_zalloc(sizeof(*candidate));
        if (!candidate)
            return AESY_E_CRYPTO;
        int32_t result = generate(candidate, name, len) ? publish(dir, file, candidate) : AESY_E_CRYPTO;
        aesy_identity_free(candidate);
        if (result != AESY_OK)
            return result;
        /* Si otro proceso ganó la carrera, ambos leemos la misma identidad publicada. */
        fd = openat(dir, file, flags);
    }
    if (fd < 0)
        return AESY_E_IO;
    int32_t result = load_identity(fd, id, name, len);
    close(fd);
    return result;
}

aesy_identity *aesy_identity_open(const uint8_t *path, size_t path_len, const uint8_t *name,
                                  size_t len, int32_t *error) {
    if (!error)
        return NULL;
    *error = AESY_E_ARG;
    if (!path || !path_len || path_len >= PATH_MAX || memchr(path, 0, path_len) ||
        path[path_len - 1] == '/' || !valid_id(name, len))
        return NULL;
    char buffer[PATH_MAX];
    memcpy(buffer, path, path_len);
    buffer[path_len] = 0;
    char *file = strrchr(buffer, '/');
    const char *parent = ".";
    if (file) {
        parent = file == buffer ? "/" : buffer;
        *file++ = 0;
    } else {
        file = buffer;
    }
    /* O_NOFOLLOW solo cubre el último componente. Fijamos también el directorio. */
    struct open_how how = {.flags = O_RDONLY | O_DIRECTORY | O_CLOEXEC,
                           .resolve = RESOLVE_NO_SYMLINKS};
    int dir = (int)syscall(SYS_openat2, AT_FDCWD, parent, &how, sizeof(how));
    if (dir < 0) {
        *error = AESY_E_IO;
        return NULL;
    }
    aesy_identity *id = OPENSSL_zalloc(sizeof(*id));
    *error = id ? open_identity(dir, file, name, len, id) : AESY_E_CRYPTO;
    close(dir);
    if (*error != AESY_OK) {
        aesy_identity_free(id);
        return NULL;
    }
    return id;
}

/* i2d_X509 puede normalizar el envoltorio ASN.1. Exigimos además los bytes
 * originales de la primera entrada del mensaje Certificate ya reensamblado. */
static void check_wire(int sent, int version, int type, const void *buf, size_t len,
                       SSL *ssl, void *arg) {
    (void)version;
    aesy_tls *tls = arg;
    const uint8_t *p = buf;
    if (sent || type != SSL3_RT_HANDSHAKE || !len || p[0] != SSL3_MT_CERTIFICATE)
        return;
    /* Cabecera (4), contexto vacío en 1.3 (1), longitud de lista (3) y de hoja (3). */
    size_t start = SSL_version(ssl) == TLS1_3_VERSION ? 11 : 10;
    tls->wire_match = false;
    if (len < start || (start == 11 && p[4] != 0))
        return;
    size_t n = ((size_t)p[start - 3] << 16) | ((size_t)p[start - 2] << 8) | p[start - 1];
    tls->wire_match = n == tls->pin_len && n <= len - start &&
                      memcmp(p + start, tls->pin, n) == 0;
}

static int verify_leaf(X509_STORE_CTX *store, void *arg) {
    aesy_tls *tls = arg;
    X509 *cert = X509_STORE_CTX_get0_cert(store);
    if (!cert)
        return 0;
    /* Incluso vencido, un autofirmado se autentica por el pin o por la
     * decisión de emparejar. TLS sigue exigiendo la prueba de posesión. */
    if (tls->pin_len) {
        uint8_t *der = NULL;
        int n = i2d_X509(cert, &der);
        bool match = tls->wire_match && n > 0 && (size_t)n == tls->pin_len &&
                     memcmp(der, tls->pin, tls->pin_len) == 0;
        OPENSSL_free(der);
        if (!match) {
            tls->failure = n > 0 ? AESY_E_PIN : AESY_E_CRYPTO;
            X509_STORE_CTX_set_error(store, X509_V_ERR_APPLICATION_VERIFICATION);
            return 0;
        }
    }
    tls->verified = true;
    return 1;
}

void aesy_tls_free(aesy_tls *tls) {
    if (tls) {
        SSL_free(tls->ssl);
        OPENSSL_free(tls->pin);
        OPENSSL_free(tls);
    }
}

static SSL *make_ssl(const aesy_identity *id, aesy_tls *tls) {
    SSL_CTX *ctx = SSL_CTX_new(TLS_method());
    if (!ctx)
        return NULL;
    uint64_t options = SSL_OP_NO_TICKET | SSL_OP_NO_COMPRESSION | SSL_OP_NO_RENEGOTIATION;
    options |= SSL_OP_NO_RX_CERTIFICATE_COMPRESSION | SSL_OP_NO_TX_CERTIFICATE_COMPRESSION;
    SSL_CTX_set_options(ctx, options);
    SSL_CTX_set_session_cache_mode(ctx, SSL_SESS_CACHE_OFF);
    SSL_CTX_set_max_cert_list(ctx, MAX_CERT);
    SSL_CTX_set_verify(ctx, SSL_VERIFY_PEER | SSL_VERIFY_FAIL_IF_NO_PEER_CERT, NULL);
    SSL_CTX_set_cert_verify_callback(ctx, verify_leaf, tls);
    if (tls->pin_len) {
        SSL_CTX_set_msg_callback(ctx, check_wire);
        SSL_CTX_set_msg_callback_arg(ctx, tls);
    }
    SSL *ssl = NULL;
    if (SSL_CTX_set_min_proto_version(ctx, TLS1_2_VERSION) &&
        SSL_CTX_set_max_proto_version(ctx, TLS1_3_VERSION) &&
        SSL_CTX_set_num_tickets(ctx, 0) && SSL_CTX_use_certificate(ctx, id->cert) &&
        SSL_CTX_use_PrivateKey(ctx, id->key) && SSL_CTX_check_private_key(ctx))
        ssl = SSL_new(ctx);
    SSL_CTX_free(ctx);
    return ssl;
}

aesy_tls *aesy_tls_new(const aesy_identity *id, int32_t role, const uint8_t *pinned,
                       size_t pinned_len, int32_t *error) {
    if (!error)
        return NULL;
    *error = AESY_E_ARG;
    if (!id || (role != AESY_ROLE_CLIENT && role != AESY_ROLE_SERVER) ||
        (!pinned && pinned_len) || pinned_len > MAX_CERT)
        return NULL;
    *error = AESY_E_CRYPTO;
    aesy_tls *tls = OPENSSL_zalloc(sizeof(*tls));
    if (!tls)
        return NULL;
    tls->pin_len = pinned_len;
    if (pinned_len && !(tls->pin = OPENSSL_memdup(pinned, pinned_len)))
        goto fail;
    tls->ssl = make_ssl(id, tls);
    if (!tls->ssl)
        goto fail;
    SSL_set0_rbio(tls->ssl, BIO_new(BIO_s_mem()));
    SSL_set0_wbio(tls->ssl, BIO_new(BIO_s_mem()));
    if (!SSL_get_rbio(tls->ssl) || !SSL_get_wbio(tls->ssl))
        goto fail;
    if (role == AESY_ROLE_CLIENT)
        SSL_set_connect_state(tls->ssl);
    else
        SSL_set_accept_state(tls->ssl);
    *error = AESY_OK;
    return tls;
fail:
    aesy_tls_free(tls);
    return NULL;
}

int32_t aesy_tls_feed(aesy_tls *tls, const uint8_t *in, size_t len) {
    if (!tls || (!in && len))
        return AESY_E_ARG;
    if (tls->failure)
        return AESY_E_STATE;
    BIO *bio = SSL_get_rbio(tls->ssl);
    if (len > INPUT_LIMIT || BIO_ctrl_pending(bio) > INPUT_LIMIT - len)
        return AESY_E_SPACE;
    if (len && BIO_write(bio, in, (int)len) != (int)len)
        return tls->failure = AESY_E_CRYPTO;
    return AESY_OK;
}

int64_t aesy_tls_drain(aesy_tls *tls, uint8_t *out, size_t cap) {
    if (!tls || (!out && cap))
        return AESY_E_ARG;
    BIO *bio = SSL_get_wbio(tls->ssl);
    size_t n = BIO_ctrl_pending(bio);
    if (n > cap)
        n = cap;
    if (!n)
        return 0;
    int got = BIO_read(bio, out, n > INT_MAX ? INT_MAX : (int)n);
    return got > 0 ? got : AESY_E_CRYPTO;
}

static int32_t ssl_error(aesy_tls *tls, int result) {
    int code = SSL_get_error(tls->ssl, result);
    if (tls->failure)
        return tls->failure;
    if (code == SSL_ERROR_WANT_READ)
        return AESY_WANT_INPUT;
    if (code == SSL_ERROR_ZERO_RETURN)
        return AESY_E_CLOSED;
    return tls->failure = code == SSL_ERROR_SSL ? AESY_E_PROTOCOL : AESY_E_CRYPTO;
}

int32_t aesy_tls_handshake(aesy_tls *tls) {
    if (!tls)
        return AESY_E_ARG;
    if (tls->failure || SSL_get_shutdown(tls->ssl))
        return AESY_E_STATE;
    if (tls->ready)
        return AESY_OK;
    ERR_clear_error();
    int result = SSL_do_handshake(tls->ssl);
    if (result != 1)
        return ssl_error(tls, result);
    if (!tls->verified || !SSL_get0_peer_certificate(tls->ssl) || SSL_session_reused(tls->ssl))
        return tls->failure = AESY_E_PROTOCOL;
    tls->ready = true;
    return AESY_OK;
}

int64_t aesy_tls_peer_cert(const aesy_tls *tls, uint8_t *out, size_t cap) {
    if (!tls)
        return AESY_E_ARG;
    if (!tls->ready || tls->failure)
        return AESY_E_STATE;
    return encode(SSL_get0_peer_certificate(tls->ssl), false, out, cap);
}

int64_t aesy_tls_read(aesy_tls *tls, uint8_t *out, size_t cap) {
    if (!tls || (!out && cap))
        return AESY_E_ARG;
    if (!tls->ready || tls->failure)
        return AESY_E_STATE;
    if (SSL_get_shutdown(tls->ssl) & SSL_RECEIVED_SHUTDOWN)
        return AESY_E_CLOSED;
    if (!cap)
        return 0;
    ERR_clear_error();
    int n = SSL_read(tls->ssl, out, cap > INT_MAX ? INT_MAX : (int)cap);
    if (n > 0)
        return n;
    int32_t error = ssl_error(tls, n);
    return error == AESY_WANT_INPUT ? 0 : error;
}

int64_t aesy_tls_write(aesy_tls *tls, const uint8_t *in, size_t len) {
    if (!tls || (!in && len) || len > MAX_WRITE)
        return AESY_E_ARG;
    if (!tls->ready || tls->failure || SSL_get_shutdown(tls->ssl))
        return AESY_E_STATE;
    if (!len)
        return 0;
    if (BIO_ctrl_pending(SSL_get_wbio(tls->ssl)) > MAX_WRITE)
        return AESY_E_SPACE;
    ERR_clear_error();
    int n = SSL_write(tls->ssl, in, (int)len);
    if (n == (int)len)
        return n;
    int32_t error = ssl_error(tls, n);
    if (error == AESY_WANT_INPUT)
        return tls->failure = AESY_E_PROTOCOL;
    return error;
}

int32_t aesy_tls_close(aesy_tls *tls) {
    if (!tls)
        return AESY_E_ARG;
    if (!tls->ready || tls->failure || (SSL_get_shutdown(tls->ssl) & SSL_SENT_SHUTDOWN))
        return AESY_E_STATE;
    ERR_clear_error();
    int result = SSL_shutdown(tls->ssl);
    return result >= 0 ? AESY_OK : ssl_error(tls, result);
}
