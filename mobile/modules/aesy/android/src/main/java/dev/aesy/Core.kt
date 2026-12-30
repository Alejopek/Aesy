package dev.aesy

class Core {
    external fun open(request: ByteArray): Long
    external fun step(id: Long, request: ByteArray): ByteArray?
    external fun close(id: Long): Int

    companion object {
        @Volatile private var loaded = false

        fun loadAndroid() {
            if (!loaded) {
                System.loadLibrary("aesy")
                loaded = true
            }
        }

        fun loadPath(path: String) {
            System.load(path)
            loaded = true
        }
    }
}
