# Soltar archivos en Aesy

El shim intercepta `wl_proxy_add_listener` para `wl_data_device` y `wl_data_offer`. En selección reenvía a la UI la oferta y sus mimes en orden; los eventos de arrastre quedan en el shim. `wl_display_disconnect` olvida el estado del display y cancela el pipe activo antes de llamar a libwayland. Los arrastres sin URI-list reciben `accept(NULL)` y acciones `NONE`; las lecturas se limitan a 1 MiB y 2 s, sin bloquear.

`native/drop/test.sh` compila con Clang 22, ASan, UBSan y advertencias como errores. Usa un compositor falso en el mismo hilo con `wl_display_create`, `socketpair`, `wl_client_create` y `wl_display_connect_to_fd`; no usa `wl_display_roundtrip` ni el display del usuario. Los siete casos pasan: URI admitida, MIME no compatible, selección y reemplazos, leave/drops, lista excesiva y emisor detenido, liberación del data device durante lectura y paso de otra clase con reemplazo de dispositivo en el mismo display. stderr queda vacío.

`blood --json check native/drop` pasa sin diagnósticos. No se probó la integración de `pkg/ui` ni Hyprland real.
