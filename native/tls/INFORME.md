# Fase 0 · Prueba A · TLS en memoria

El shim tiene 501 líneas de C23. Probado en Linux x86-64 con Clang 23.1.4 y
OpenSSL 3.6.5 del sistema. El análisis estático de Clang terminó sin diagnósticos.

## Decisiones

- OpenSSL comprueba la posesión de la clave. La verificación de la hoja compara el DER
  completo con el pin durante el saludo y verifica también los bytes recibidos antes
  de cualquier normalización ASN.1. Un pin distinto activa una alerta fatal.
- Aceptamos autofirmados vencidos tanto con pin como sin él. La confianza depende del
  certificado fijado o de la decisión de emparejar. Sin pin el par sigue sin autenticar
  para la aplicación. Las identidades nuevas duran 3650 días.
- Cada sesión tiene su propio contexto, sin caché ni tickets. El límite de entrada
  pendiente es de 256 KiB y cada escritura admite hasta 1 MiB. Para certificados
  y PEM se usa un límite de 100 KiB. Hay que vaciar la salida tras cada operación.
- La identidad usa P-256. Se abre el directorio con `openat2` y `RESOLVE_NO_SYMLINKS`.
  Se publica el temporal 0600 con `renameat2` y `RENAME_NOREPLACE`, se sincronizan
  archivo y directorio y ambos procesos leen al ganador. Estas llamadas requieren Linux.
  La aplicación debe preparar el directorio privado 0700.

## Alcance

Las pruebas usan dos shims o un shim y un par OpenSSL en memoria. Los dos objetivos
de libFuzzer se ejecutan en paralelo con ASan y UBSan durante 30 segundos cada uno.
Las bibliotecas del sistema no se recompilaron con instrumentación.

Quedan fuera la integración con Blood, los plazos y los paquetes de identidad (incluido
ID-2), el ping con KDE Connect en Android y la revisión independiente. El corte de
transporte se simula interrumpiendo la entrada y liberando la sesión, ya que la API
no recibe EOF. No se simuló otro UID ni un fallo de disco o de alimentación.

## Salida de las pruebas

```text
$ time native/tls/test.sh
OK LO-1 ID-1 ID-5 identidad, permisos, enlaces, CN y creación concurrente
OK PA-1 SHA-256 de abc y bytes aleatorios
OK ID-1 PA-1 CN, SPKI, CN duplicado, NUL y límites DER
OK ID-3 ID-4 AR-4 ambos roles, TLS 1.2/1.3, pin, vencido, sin certificado y rechazo de TLS 1.1
OK ID-4 LI-5 corte durante el saludo, basura, estados y límite de 256 KiB
OK ID-3 ID-4 AR-4 dos shims con y sin pin, byte a byte, 1 MiB y cierre ordenado

real	0m12.327s
user	0m2.825s
sys	0m0.386s

$ time native/tls/test.sh --fuzz
OK LO-1 ID-1 ID-5 identidad, permisos, enlaces, CN y creación concurrente
OK PA-1 SHA-256 de abc y bytes aleatorios
OK ID-1 PA-1 CN, SPKI, CN duplicado, NUL y límites DER
OK ID-3 ID-4 AR-4 ambos roles, TLS 1.2/1.3, pin, vencido, sin certificado y rechazo de TLS 1.1
OK ID-4 LI-5 corte durante el saludo, basura, estados y límite de 256 KiB
OK ID-3 ID-4 AR-4 dos shims con y sin pin, byte a byte, 1 MiB y cierre ordenado
OK libFuzzer tls 30 s
stat::number_of_executed_units: 2553
stat::average_exec_per_sec:     82
stat::new_units_added:          47
stat::slowest_unit_time_sec:    0
stat::peak_rss_mb:              380
OK libFuzzer der 30 s
stat::number_of_executed_units: 74889
stat::average_exec_per_sec:     2415
stat::new_units_added:          19
stat::slowest_unit_time_sec:    0
stat::peak_rss_mb:              478

real	0m47.950s
user	0m34.844s
sys	0m3.122s
```
