#!/usr/bin/env bash
# Copia a `src/compartido/` los paquetes propios que usa la app. Blood Native arma su `workspace.blood` solo con la
# carpeta de la app y Blood no acepta miembros de afuera ni enlaces, pero sí varios namespaces en un paquete.
set -euo pipefail
cd "$(dirname "$0")"
nuevo=$(mktemp -d -p src .compartido.XXXX)
trap 'rm -rf -- "$nuevo"' EXIT
for p in core model theme sound; do
    mkdir "$nuevo/$p"
    for f in ../$p/src/*.blood; do [[ $f == *_tests.blood ]] || cp -p "$f" "$nuevo/$p/"; done
done
rm -rf src/compartido
mv "$nuevo" src/compartido
