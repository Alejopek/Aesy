#define _GNU_SOURCE
#include "aesy_tls.h"

#include <assert.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

#include <openssl/err.h>
#include <openssl/ssl.h>

static const uint8_t alice[] = "A12345678901234567890123456789-_";
static const uint8_t bob[] = "b1234567890123456789012345678901234567";
enum { BLOCK = 16384, MIB = 1024 * 1024 };
typedef struct {
    uint8_t bytes[1024];
    size_t len;
} certificate;

static certificate own(const aesy_identity *id) {
    certificate cert = {0};
    int64_t n = aesy_identity_cert(id, cert.bytes, sizeof(cert.bytes));
    assert(n > 0);
    cert.len = (size_t)n;
    return cert;
}

static aesy_identity *identity(const char *path, const uint8_t *name, int32_t expected) {
    int32_t error = 123;
    aesy_identity *id = aesy_identity_open((const uint8_t *)path, strlen(path), name,
                                          strlen((const char *)name), &error);
    assert(error == expected && (id != NULL) == (expected == AESY_OK));
    return id;
}

static void race(void) {
    int pipefd[2];
    assert(pipe(pipefd) == 0);
    pid_t pid = fork();
    assert(pid >= 0);
    aesy_identity *id = identity("race", alice, AESY_OK);
    certificate cert = own(id);
    aesy_identity_free(id);
    if (pid == 0) {
        close(pipefd[0]);
        assert(write(pipefd[1], cert.bytes, cert.len) == (ssize_t)cert.len);
        _exit(0);
    }
    close(pipefd[1]);
    uint8_t tmp[1024];
    assert(read(pipefd[0], tmp, sizeof(tmp)) == (ssize_t)cert.len);
    assert(memcmp(tmp, cert.bytes, cert.len) == 0);
    close(pipefd[0]);
    int status;
    assert(waitpid(pid, &status, 0) == pid && WIFEXITED(status) && WEXITSTATUS(status) == 0);
}

static void key_first(void) {
    BIO *in = BIO_new_file("id", "rb");
    assert(in);
    X509 *x = PEM_read_bio_X509(in, NULL, NULL, NULL);
    EVP_PKEY *key = PEM_read_bio_PrivateKey(in, NULL, NULL, NULL);
    assert(x && key);
    BIO_free(in);
    mode_t old = umask(0077);
    BIO *out = BIO_new_file("reversed", "wb");
    umask(old);
    assert(out && PEM_write_bio_PrivateKey(out, key, NULL, NULL, 0, NULL, NULL) == 1);
    assert(PEM_write_bio_X509(out, x) == 1);
    BIO_free(out);
    X509_free(x);
    EVP_PKEY_free(key);
    aesy_identity *copy = identity("reversed", alice, AESY_OK);
    aesy_identity_free(copy);
}

static void files(void) {
    race();
    mode_t old = umask(0777);
    aesy_identity *id = identity("./id", alice, AESY_OK);
    umask(old);
    certificate a = own(id);
    aesy_identity_free(id);
    struct stat st;
    assert(stat("id", &st) == 0 && (st.st_mode & 07777) == 0600 && st.st_uid == getuid());
    id = identity("id", alice, AESY_OK);
    certificate b = own(id);
    assert(a.len == b.len && !memcmp(a.bytes, b.bytes, a.len));
    aesy_identity_free(id);
    key_first();
    identity("id", bob, AESY_E_ARG);
    assert(chmod("id", 0644) == 0);
    identity("id", alice, AESY_E_IO);
    assert(chmod("id", 0600) == 0);
    assert(symlink("id", "link") == 0 && symlink(".", "parent") == 0);
    identity("link", alice, AESY_E_IO);
    identity("parent/id", alice, AESY_E_IO);
    assert(mkfifo("fifo", 0600) == 0);
    identity("fifo", alice, AESY_E_IO);
    int32_t error;
    assert(!aesy_identity_open((const uint8_t *)"id\0x", 4, alice, 32, &error) && error == AESY_E_ARG);
    assert(!aesy_identity_open(alice, SIZE_MAX, alice, 32, &error) && error == AESY_E_ARG);
    assert(!aesy_identity_open(alice, 1, bob, SIZE_MAX, &error) && error == AESY_E_ARG);
    identity("id", alice + 1, AESY_E_ARG);
    identity("id", (const uint8_t *)"/12345678901234567890123456789-_", AESY_E_ARG);
    puts("OK LO-1 ID-1 ID-5 identidad, permisos, enlaces, CN y creación concurrente");
}

static void invalid_der(const uint8_t *der, size_t n) {
    uint8_t out[512] = {42};
    assert(aesy_cert_cn(der, n, out, sizeof(out)) < 0);
    assert(aesy_cert_spki(der, n, out, sizeof(out)) < 0);
    assert(out[0] == 42);
}

static void fields(const aesy_identity *id) {
    certificate cert = own(id);
    uint8_t out[1024] = {42};
    assert(aesy_identity_cert(id, out, 1) == AESY_E_SPACE && out[0] == 42);
    assert(aesy_cert_cn(cert.bytes, cert.len, out, 1) == AESY_E_SPACE && out[0] == 42);
    assert(aesy_cert_spki(cert.bytes, cert.len, out, 1) == AESY_E_SPACE && out[0] == 42);
    assert(aesy_cert_cn(cert.bytes, cert.len, out, sizeof(out)) == 32 && !memcmp(out, alice, 32));
    int64_t n = aesy_cert_spki(cert.bytes, cert.len, out, sizeof(out));
    assert(n > 0);
    const uint8_t *p = cert.bytes;
    X509 *x = d2i_X509(NULL, &p, (long)cert.len);
    assert(x && X509_verify(x, X509_get0_pubkey(x)) == 1);
    uint8_t *spki = NULL;
    assert(i2d_PUBKEY(X509_get0_pubkey(x), &spki) == n && !memcmp(spki, out, (size_t)n));
    OPENSSL_free(spki);
    invalid_der(cert.bytes, SIZE_MAX);
    invalid_der(cert.bytes, cert.len + 1);
    invalid_der(cert.bytes, cert.len - 1);
    uint8_t *cn = memmem(cert.bytes, cert.len, alice, 32);
    assert(cn);
    cn = memmem(cn + 32, (size_t)(cert.bytes + cert.len - cn - 32), alice, 32);
    assert(cn);
    cn[8] = 0;
    invalid_der(cert.bytes, cert.len);
    EVP_PKEY *key = EVP_EC_gen("prime256v1");
    assert(key && X509_NAME_add_entry_by_NID(X509_get_subject_name(x), NID_commonName,
                                             MBSTRING_ASC, bob, 38, -1, 0));
    assert(X509_sign(x, key, EVP_sha256()) > 0);
    uint8_t *dup = NULL;
    int len = i2d_X509(x, &dup);
    assert(len > 0);
    invalid_der(dup, (size_t)len);
    OPENSSL_free(dup);
    EVP_PKEY_free(key);
    X509_free(x);
    puts("OK ID-1 PA-1 CN, SPKI, CN duplicado, NUL y límites DER");
}

static void hashes(void) {
    static const uint8_t digest[] = {
        0xba,0x78,0x16,0xbf,0x8f,0x01,0xcf,0xea,0x41,0x41,0x40,0xde,0x5d,0xae,0x22,0x23,
        0xb0,0x03,0x61,0xa3,0x96,0x17,0x7a,0x9c,0xb4,0x10,0xff,0x61,0xf2,0x00,0x15,0xad};
    uint8_t buf[32];
    assert(aesy_sha256((const uint8_t *)"abc", 3, buf, sizeof(buf)) == AESY_OK);
    assert(memcmp(buf, digest, sizeof(buf)) == 0);
    uint8_t parts[32];
    aesy_digest *running = aesy_digest_new();
    for (int i = 0; i < 2; i++) {
        assert(aesy_digest_add(running, (const uint8_t *)"ab", 2) == AESY_OK);
        assert(aesy_digest_add(running, NULL, 0) == AESY_OK);
        assert(aesy_digest_add(running, (const uint8_t *)"c", 1) == AESY_OK);
        assert(aesy_digest_finish(running, parts, 32) == AESY_OK && !memcmp(parts, buf, 32));
    }
    assert(aesy_digest_add(running, NULL, 1) == AESY_E_ARG && aesy_digest_add(NULL, parts, 1) == AESY_E_ARG);
    assert(aesy_digest_finish(running, parts, 31) == AESY_E_ARG && aesy_digest_finish(NULL, parts, 32) == AESY_E_ARG);
    aesy_digest_free(running);
    aesy_digest_free(NULL);
    assert(aesy_sha256(NULL, 0, buf, 31) == AESY_E_ARG);
    assert(aesy_sha256(NULL, 0, buf, 32) == AESY_OK);
    assert(aesy_sha256(alice, SIZE_MAX, buf, 32) == AESY_E_ARG);
    assert(aesy_random(buf, SIZE_MAX) == AESY_E_ARG);
    assert(aesy_random(buf, sizeof(buf)) == AESY_OK);
    puts("OK PA-1 SHA-256 de abc y bytes aleatorios");
}

static aesy_tls *session(const aesy_identity *id, int role, const certificate *pin) {
    int32_t error = 1;
    aesy_tls *s = aesy_tls_new(id, role, pin ? pin->bytes : NULL, pin ? pin->len : 0, &error);
    assert(s && error == AESY_OK);
    return s;
}

static int accept_cert(int ok, X509_STORE_CTX *ctx) {
    (void)ok;
    (void)ctx;
    return 1;
}

static SSL *reference(int shim_role, int version, bool with_cert) {
    SSL_CTX *ctx = SSL_CTX_new(TLS_method());
    assert(ctx);
    if (version == TLS1_1_VERSION)
        SSL_CTX_set_security_level(ctx, 0);
    assert(SSL_CTX_set_min_proto_version(ctx, version) && SSL_CTX_set_max_proto_version(ctx, version));
    SSL_CTX_set_verify(ctx, SSL_VERIFY_PEER | SSL_VERIFY_FAIL_IF_NO_PEER_CERT, accept_cert);
    if (with_cert) {
        assert(SSL_CTX_use_certificate_file(ctx, "peer", SSL_FILETYPE_PEM) == 1);
        assert(SSL_CTX_use_PrivateKey_file(ctx, "peer", SSL_FILETYPE_PEM) == 1);
    }
    SSL *ssl = SSL_new(ctx);
    assert(ssl);
    SSL_CTX_free(ctx);
    SSL_set_bio(ssl, BIO_new(BIO_s_mem()), BIO_new(BIO_s_mem()));
    if (shim_role == AESY_ROLE_SERVER)
        SSL_set_connect_state(ssl);
    else
        SSL_set_accept_state(ssl);
    return ssl;
}

static void check_peer(aesy_tls *s, const certificate *cert) {
    uint8_t out[1024] = {42};
    assert(aesy_tls_peer_cert(s, out, 1) == AESY_E_SPACE && out[0] == 42);
    assert(aesy_tls_peer_cert(s, out, sizeof(out)) == (int64_t)cert->len);
    assert(!memcmp(out, cert->bytes, cert->len));
}

static void expire_reference(SSL *r, certificate *cert) {
    X509 *x = SSL_get_certificate(r);
    assert(x && X509_time_adj_ex(X509_getm_notBefore(x), -10, 0, NULL));
    assert(X509_time_adj_ex(X509_getm_notAfter(x), -1, 0, NULL));
    assert(X509_sign(x, SSL_get_privatekey(r), EVP_sha256()) > 0);
    assert(X509_cmp_current_time(X509_get0_notAfter(x)) < 0);
    uint8_t *der = NULL;
    int n = i2d_X509(x, &der);
    assert(n > 0 && (size_t)n <= sizeof(cert->bytes));
    cert->len = (size_t)n;
    memcpy(cert->bytes, der, cert->len);
    OPENSSL_free(der);
}

static void observe_alert(int sent, int version, int type, const void *buf, size_t len,
                          SSL *ssl, void *arg) {
    (void)version;
    (void)ssl;
    if (!sent && type == SSL3_RT_ALERT && len == 2 && ((const uint8_t *)buf)[0] == SSL3_AL_FATAL)
        *(bool *)arg = true;
}

enum test_pin { NORMAL, EXPIRED_PIN, EXPIRED_UNPAIRED };

static void negotiate(const aesy_identity *id, int role, int version, const certificate *peer,
                      int expected, enum test_pin mode) {
    SSL *r = reference(role, version, peer != NULL);
    bool alert = false;
    SSL_set_msg_callback(r, observe_alert);
    SSL_set_msg_callback_arg(r, &alert);
    certificate expired;
    if (mode != NORMAL) {
        expire_reference(r, &expired);
        peer = &expired;
    }
    certificate pin = {0};
    if (peer && mode != EXPIRED_UNPAIRED)
        pin = *peer;
    if (expected == AESY_E_PIN)
        pin.bytes[pin.len - 1] ^= 1; /* Mismo CN y SPKI, firma distinta. */
    aesy_tls *s = session(id, role, &pin);
    memset(&pin, 0, sizeof(pin));
    uint8_t buf[BLOCK];
    bool done = false;
    for (int round = 0; round < 10; round++) {
        int32_t rc = aesy_tls_handshake(s);
        int64_t n = aesy_tls_drain(s, buf, sizeof(buf));
        assert(n >= 0 && n <= BLOCK);
        if (rc < 0) {
            assert(rc == expected);
            if (rc == AESY_E_PIN) {
                assert(n > 0 && BIO_write(SSL_get_rbio(r), buf, (int)n) == n);
                ERR_clear_error();
                assert(SSL_read(r, buf, BLOCK) <= 0 && alert);
                assert(aesy_tls_peer_cert(s, buf, sizeof(buf)) == AESY_E_STATE);
                assert(aesy_tls_handshake(s) == AESY_E_STATE);
                assert(aesy_tls_write(s, alice, 32) == AESY_E_STATE);
            }
            done = true;
            break;
        }
        if (n)
            assert(BIO_write(SSL_get_rbio(r), buf, (int)n) == n);
        ERR_clear_error();
        int success = SSL_do_handshake(r);
        if (success != 1) {
            int error = SSL_get_error(r, success);
            assert(error == SSL_ERROR_WANT_READ || (expected == AESY_E_PROTOCOL && error == SSL_ERROR_SSL));
        }
        while (BIO_ctrl_pending(SSL_get_wbio(r))) {
            int num = BIO_read(SSL_get_wbio(r), buf, BLOCK);
            assert(num > 0 && aesy_tls_feed(s, buf, (size_t)num) == AESY_OK);
        }
        if (rc == AESY_OK && success == 1) {
            assert(expected == AESY_OK && SSL_version(r) == version && !SSL_session_reused(r));
            assert(SSL_get0_peer_certificate(r) && SSL_get_current_compression(r) == NULL);
            check_peer(s, peer);
            if (role == AESY_ROLE_SERVER)
                assert(!SSL_SESSION_has_ticket(SSL_get_session(r)));
            done = true;
            break;
        }
    }
    assert(done);
    SSL_free(r);
    aesy_tls_free(s);
}

static void versions(const aesy_identity *id, const aesy_identity *other) {
    certificate peer = own(other);
    for (int role = 0; role <= 1; role++) {
        for (int v = TLS1_2_VERSION; v <= TLS1_3_VERSION; v++) {
            negotiate(id, role, v, &peer, AESY_OK, NORMAL);
            negotiate(id, role, v, &peer, AESY_E_PIN, NORMAL);
            negotiate(id, role, v, NULL, AESY_E_PROTOCOL, NORMAL);
            negotiate(id, role, v, &peer, AESY_OK, EXPIRED_PIN);
            negotiate(id, role, v, &peer, AESY_OK, EXPIRED_UNPAIRED);
        }
        negotiate(id, role, TLS1_1_VERSION, &peer, AESY_E_PROTOCOL, NORMAL);
    }
    puts("OK ID-3 ID-4 AR-4 ambos roles, TLS 1.2/1.3, pin, vencido, sin certificado y rechazo de TLS 1.1");
}

static void seed(const char *path, const uint8_t *data, size_t len) {
    FILE *file = fopen(path, "wb");
    assert(file && fwrite(data, 1, len, file) == len && fclose(file) == 0);
}

static void interrupted(const aesy_identity *id, bool seeds) {
    aesy_tls *s = session(id, AESY_ROLE_SERVER, NULL);
    aesy_tls *c = session(id, AESY_ROLE_CLIENT, NULL);
    uint8_t buf[BLOCK];
    assert(aesy_tls_handshake(c) == AESY_WANT_INPUT);
    int64_t n = aesy_tls_drain(c, buf, sizeof(buf));
    assert(n > 8 && n <= BLOCK);
    if (seeds) {
        certificate cert = own(id);
        seed("der/leaf", cert.bytes, cert.len);
        seed("tls/client", buf, (size_t)n);
        aesy_tls *server = session(id, AESY_ROLE_SERVER, NULL);
        assert(aesy_tls_feed(server, buf, (size_t)n) == AESY_OK);
        assert(aesy_tls_handshake(server) == AESY_WANT_INPUT);
        uint8_t response[BLOCK];
        int64_t len = aesy_tls_drain(server, response, BLOCK);
        assert(len > 0 && len <= BLOCK);
        seed("tls/server", response, (size_t)len);
        aesy_tls_free(server);
    }
    assert(aesy_tls_feed(s, buf, (size_t)n / 2) == AESY_OK);
    assert(aesy_tls_handshake(s) == AESY_WANT_INPUT);
    assert(aesy_tls_handshake(s) == AESY_WANT_INPUT);
    assert(aesy_tls_close(s) == AESY_E_STATE);
    assert(aesy_tls_read(s, buf, 1) == AESY_E_STATE);
    assert(aesy_tls_peer_cert(s, buf, 1) == AESY_E_STATE);
    aesy_tls_free(s);
    aesy_tls_free(c);

    s = session(id, AESY_ROLE_SERVER, NULL);
    assert(aesy_tls_feed(s, alice, 32) == AESY_OK);
    assert(aesy_tls_handshake(s) == AESY_E_PROTOCOL);
    assert(aesy_tls_feed(s, bob, 38) == AESY_E_STATE);
    assert(aesy_tls_handshake(s) == AESY_E_STATE);
    aesy_tls_free(s);

    s = session(id, AESY_ROLE_SERVER, NULL);
    assert(aesy_tls_feed(s, buf, SIZE_MAX) == AESY_E_SPACE);
    for (int i = 0; i < 16; i++)
        assert(aesy_tls_feed(s, buf, BLOCK) == AESY_OK);
    assert(aesy_tls_feed(s, buf, 1) == AESY_E_SPACE);
    assert(aesy_tls_feed(s, NULL, 0) == AESY_OK);
    aesy_tls_free(s);
    int32_t error;
    assert(!aesy_tls_new(id, 3, NULL, 0, &error) && error == AESY_E_ARG);
    assert(!aesy_tls_new(id, 1, buf, SIZE_MAX, &error) && error == AESY_E_ARG);
    assert(!aesy_tls_new(id, 1, NULL, 1, &error) && error == AESY_E_ARG);
    puts("OK ID-4 LI-5 corte durante el saludo, basura, estados y límite de 256 KiB");
}

static void transfer(aesy_tls *from, aesy_tls *to) {
    uint8_t buf[BLOCK];
    int64_t n;
    while ((n = aesy_tls_drain(from, buf, sizeof(buf))) > 0) {
        for (int64_t i = 0; i < n; i++) {
            assert(aesy_tls_feed(to, &buf[i], 1) == AESY_OK);
            int32_t rc = aesy_tls_handshake(to);
            assert(rc == AESY_WANT_INPUT || rc == AESY_OK);
        }
    }
    assert(n == 0);
}

static void exchange(aesy_tls *from, aesy_tls *to) {
    uint8_t buf[BLOCK];
    assert(aesy_tls_read(to, buf, sizeof(buf)) == 0);
    assert(aesy_tls_write(from, alice, 32) == 32);
    int64_t got = 0;
    int64_t n;
    while ((n = aesy_tls_drain(from, buf, 1)) == 1) {
        assert(aesy_tls_feed(to, buf, 1) == AESY_OK);
        int64_t count = aesy_tls_read(to, buf, sizeof(buf));
        assert(count == 0 || (count == 32 && !memcmp(buf, alice, 32)));
        got += count;
    }
    assert(n == 0 && got == 32);

    uint8_t *data = malloc(MIB);
    assert(data && aesy_random(data, MIB) == AESY_OK);
    assert(aesy_tls_write(from, data, SIZE_MAX) == AESY_E_ARG);
    assert(aesy_tls_write(from, data, MIB + 1) == AESY_E_ARG);
    assert(aesy_tls_write(from, data, MIB) == MIB);
    got = 0;
    while ((n = aesy_tls_drain(from, buf, sizeof(buf))) > 0) {
        assert(aesy_tls_feed(to, buf, (size_t)n) == AESY_OK);
        int64_t count;
        while ((count = aesy_tls_read(to, buf, sizeof(buf))) > 0) {
            assert(count <= MIB - got && !memcmp(buf, data + got, (size_t)count));
            got += count;
        }
        assert(count == 0);
    }
    assert(n == 0 && got == MIB);
    free(data);
}

static void shutdown_one(aesy_tls *from, aesy_tls *to) {
    uint8_t buf[BLOCK];
    assert(aesy_tls_close(from) == AESY_OK);
    assert(aesy_tls_write(from, alice, 1) == AESY_E_STATE);
    int64_t n = aesy_tls_drain(from, buf, sizeof(buf));
    assert(n > 0 && aesy_tls_feed(to, buf, (size_t)n) == AESY_OK);
    assert(aesy_tls_read(to, buf, sizeof(buf)) == AESY_E_CLOSED);
}

static void pair(bool pinned) {
    aesy_identity *id = identity("id", alice, AESY_OK);
    aesy_identity *other = identity("peer", bob, AESY_OK);
    certificate a = own(id), b = own(other);
    aesy_tls *c = session(id, AESY_ROLE_CLIENT, pinned ? &b : NULL);
    aesy_tls *s = session(other, AESY_ROLE_SERVER, pinned ? &a : NULL);
    aesy_identity_free(id);
    aesy_identity_free(other);
    assert(aesy_tls_handshake(c) == AESY_WANT_INPUT);
    for (int i = 0; i < 4; i++) {
        transfer(c, s);
        transfer(s, c);
    }
    assert(aesy_tls_handshake(c) == AESY_OK && aesy_tls_handshake(s) == AESY_OK);
    check_peer(c, &b);
    check_peer(s, &a);
    exchange(c, s);
    exchange(s, c);
    shutdown_one(c, s);
    shutdown_one(s, c);
    aesy_tls_free(c);
    aesy_tls_free(s);
}

int main(int argc, char **argv) {
    (void)argv;
    files();
    hashes();
    aesy_identity *id = identity("id", alice, AESY_OK);
    aesy_identity *other = identity("peer", bob, AESY_OK);
    fields(id);
    versions(id, other);
    interrupted(id, argc > 1);
    aesy_identity_free(id);
    aesy_identity_free(other);
    pair(false);
    pair(true);
    puts("OK ID-3 ID-4 AR-4 dos shims con y sin pin, byte a byte, 1 MiB y cierre ordenado");
    return 0;
}
