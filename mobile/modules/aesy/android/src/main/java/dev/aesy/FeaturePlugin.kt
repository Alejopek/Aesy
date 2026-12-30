package dev.aesy

// Interfaz chica para enganchar módulos futuros (archivos, notificaciones, multimedia).
interface FeaturePlugin {
    fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit)
    fun onDeviceConnected(deviceId: String, send: (String, JsonObj) -> Unit) {}
    fun stop() {}
}
