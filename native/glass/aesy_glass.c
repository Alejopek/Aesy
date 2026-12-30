// Intercepta tres funciones de libwgpu_native, que el ejecutable enlaza en forma dinámica: gana la definición de acá, y
// la original se busca con dlsym. No toca memoria de `pkg/ui`: solo cambia dos valores de lo que ya le pasa a wgpu.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <stdbool.h>
#include <stddef.h>

#if __has_include(<webgpu/webgpu.h>)
#include <webgpu/webgpu.h>

enum { VIEWS = 4 };
static bool wanted, can;
static WGPUSurface surface;
static WGPUSurfaceConfiguration last;
static WGPUTextureFormat views[VIEWS];

static void *original(const char *name) { return dlsym(RTLD_NEXT, name); }

WGPUStatus wgpuSurfaceGetCapabilities(WGPUSurface s, WGPUAdapter adapter, WGPUSurfaceCapabilities *caps) {
    static WGPUProcSurfaceGetCapabilities real;
    if (!real) real = (WGPUProcSurfaceGetCapabilities)original("wgpuSurfaceGetCapabilities");
    WGPUStatus status = real(s, adapter, caps);
    can = false;
    for (size_t i = 0; status == WGPUStatus_Success && i < caps->alphaModeCount; i++)
        can |= caps->alphaModes[i] == WGPUCompositeAlphaMode_Premultiplied;
    return status;
}

static void configure(void) {
    static WGPUProcSurfaceConfigure real;
    if (!real) real = (WGPUProcSurfaceConfigure)original("wgpuSurfaceConfigure");
    WGPUSurfaceConfiguration c = last;
    if (wanted && can) c.alphaMode = WGPUCompositeAlphaMode_Premultiplied;
    real(surface, &c);
}

void wgpuSurfaceConfigure(WGPUSurface s, const WGPUSurfaceConfiguration *c) {
    surface = s;
    last = *c;
    // Los formatos se guardan acá: el puntero que llega puede no durar.
    last.viewFormatCount = c->viewFormatCount < VIEWS ? c->viewFormatCount : VIEWS;
    for (size_t i = 0; i < last.viewFormatCount; i++) views[i] = c->viewFormats[i];
    last.viewFormats = views;
    last.nextInChain = NULL;
    configure();
}

WGPURenderPassEncoder wgpuCommandEncoderBeginRenderPass(WGPUCommandEncoder e, const WGPURenderPassDescriptor *d) {
    static WGPUProcCommandEncoderBeginRenderPass real;
    if (!real) real = (WGPUProcCommandEncoderBeginRenderPass)original("wgpuCommandEncoderBeginRenderPass");
    if (!wanted || !can || d->colorAttachmentCount != 1) return real(e, d);
    // El fondo empieza vacío: lo que la ventana no pinte se ve a través.
    WGPURenderPassColorAttachment color = *d->colorAttachments;
    color.clearValue = (WGPUColor){0};
    WGPURenderPassDescriptor clear = *d;
    clear.colorAttachments = &color;
    return real(e, &clear);
}

// Se llama entre dos cuadros y desde el mismo hilo que dibuja: no hay una imagen a medio pintar.
int aesy_glass_set(int on) {
    bool before = wanted;
    wanted = on != 0;
    if (surface && before != wanted) configure();
    return !surface || can;
}
#else
// Sin wgpu no hay ventana: es como compilan las pruebas.
int aesy_glass_set(int on) { return !on; }
#endif
