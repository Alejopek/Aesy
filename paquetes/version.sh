# Lo que comparten `compilar.sh` y `armar.sh`. Se lee desde la raíz del repositorio.
version=$(sed -n 's/^pub const RELEASE: str = "\([0-9.]*\)"$/\1/p' core/src/wire.blood)
salida=build/paquetes nombre=aesy-$version-linux-x86_64
raiz=$salida/$nombre
arma=$(mktemp -d "${TMPDIR:-/var/tmp}/aesy.XXXXXX")
trap 'rm -rf -- "$arma"' EXIT
# bajar DIRECCIÓN SHA256 ARCHIVO
bajar() { curl -fsSL --proto =https --max-time 120 -o "$3" "$1"; sha256sum -c --quiet <<<"$2  $3"; }
