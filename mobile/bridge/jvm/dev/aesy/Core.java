package dev.aesy;

import static java.nio.charset.StandardCharsets.UTF_8;

/** La biblioteca cargada en una máquina virtual real. En Android la misma clase está en Kotlin. */
final class Core {
    native long open(byte[] request);
    native byte[] step(long id, byte[] request);
    native int close(long id);

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) throws Exception {
        System.load(args[0]);
        var core = new Core();
        var me = "{\"id\":\"0123456789abcdef0123456789abcdef\",\"name\":\"ñandú\",\"kind\":\"phone\",\"port\":1716,"
            + "\"spki\":\"AQI=\",\"accepts\":[],\"sends\":[],\"state\":\"\"}";
        check(core.open(new byte[0]) == 0 && core.open("{".getBytes(UTF_8)) == 0 && core.open(null) == 0, "pedido roto");
        check(core.step(7, "{}".getBytes(UTF_8)) == null, "sesión inexistente");
        long id = core.open(me.getBytes(UTF_8));
        check(id != 0, "open");
        var ask = "{\"do\":\"announcement\",\"mono\":1,\"wall\":1}".getBytes(UTF_8);
        for (int i = 0; i < 20000; i++) {
            var reply = new String(core.step(id, ask), UTF_8);
            var data = reply.replaceAll(".*\"data\":\"([^\"]*)\".*", "$1");
            if (i == 0) check(new String(java.util.Base64.getDecoder().decode(data), UTF_8).contains("ñandú"), reply);
        }
        // Desde otro hilo también, uno por vez.
        var seen = new byte[1][];
        var other = new Thread(() -> seen[0] = core.step(id, ask));
        other.start();
        other.join();
        check(seen[0] != null, "otro hilo");
        check(core.close(id) == 1 && core.close(id) == 0 && core.step(id, ask) == null, "close");
        System.out.println("OK JNI: 20000 pedidos, otro hilo, pedidos rotos y cierre doble");
    }
}
