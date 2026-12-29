#include "aesy_tls.h"

#include <assert.h>
#include <stdlib.h>

#ifdef FUZZ_TLS
static aesy_identity *id;

static void cleanup(void) {
    aesy_identity_free(id);
}

int LLVMFuzzerInitialize(int *argc, char ***argv) {
    (void)argc;
    (void)argv;
    static const uint8_t name[] = "A12345678901234567890123456789-_";
    int32_t error;
    id = aesy_identity_open((const uint8_t *)"fuzzer.pem", 10, name, sizeof(name) - 1, &error);
    assert(id && atexit(cleanup) == 0);
    return 0;
}

static void handshake(const uint8_t *data, size_t size, int role) {
    int32_t error;
    aesy_tls *s = aesy_tls_new(id, role, NULL, 0, &error);
    assert(s);
    size_t first = size / 2;
    uint8_t out[4096];
    assert(aesy_tls_feed(s, data, first) == AESY_OK);
    if (aesy_tls_handshake(s) == AESY_WANT_INPUT) {
        aesy_tls_drain(s, out, sizeof(out));
        assert(aesy_tls_feed(s, data + first, size - first) == AESY_OK);
        aesy_tls_handshake(s);
    }
    aesy_tls_drain(s, out, sizeof(out));
    aesy_tls_free(s);
}

int LLVMFuzzerTestOneInput(const uint8_t *data, size_t size) {
    if (size <= 256 * 1024) {
        handshake(data, size, AESY_ROLE_SERVER);
        handshake(data, size, AESY_ROLE_CLIENT);
    }
    return 0;
}
#else
int LLVMFuzzerTestOneInput(const uint8_t *data, size_t size) {
    uint8_t out[4096];
    aesy_cert_cn(data, size, out, sizeof(out));
    aesy_cert_spki(data, size, out, sizeof(out));
    return 0;
}
#endif
