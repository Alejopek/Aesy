#!/usr/bin/env bash
# Con lo que dejó `compilar.sh`, arma en `build/paquetes` el .tar.gz, el .deb, el .rpm y la AppImage. También en ese Ubuntu.
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
. paquetes/version.sh
export SOURCE_DATE_EPOCH=${SOURCE_DATE_EPOCH:-$(stat -c %Y core/src/wire.blood)}
desktop-file-validate "$raiz/usr/share/applications/aesy.desktop"
appstreamcli validate --no-net "$raiz/usr/share/metainfo/io.github.alejopek.aesy.metainfo.xml"
resumen="Your phone and your PC, connected"
detalle="Links a Linux PC and an Android phone over your own network: notifications, files, clipboard, music, volume, a touchpad and
the phone's screen. It speaks KDE Connect's protocol. Experimental and unaudited."

tar czf "$salida/$nombre.tar.gz" --owner=0 --group=0 --sort=name --mtime="@$SOURCE_DATE_EPOCH" -C "$salida" "$nombre"

# .deb
deb=$arma/deb; mkdir -p "$deb/DEBIAN" "$arma/debian"
cp -a "$raiz/usr" "$deb/"
mkdir -p "$deb/usr/share/doc"; mv "$deb/usr/share/licenses/aesy" "$deb/usr/share/doc/aesy"; rmdir "$deb/usr/share/licenses"
mv "$deb/usr/share/doc/aesy/LICENSE" "$deb/usr/share/doc/aesy/copyright"
printf 'Source: aesy\n' >"$arma/debian/control"
dependen=$(cd "$arma" && dpkg-shlibdeps -O -l"$deb/usr/lib/aesy" "$deb"/usr/bin/* "$deb"/usr/lib/aesy/*.so | sed -n 's/^shlibs:Depends=//p')
cat >"$deb/DEBIAN/control" <<FIN
Package: aesy
Version: $version
Architecture: amd64
Section: net
Priority: optional
Maintainer: Alejopek <134131436+Alejopek@users.noreply.github.com>
Homepage: https://github.com/Alejopek/Aesy
Installed-Size: $(du -sk "$deb/usr" | cut -f 1)
Depends: $dependen
Recommends: libvulkan1, mesa-vulkan-drivers, xdg-desktop-portal, xdg-user-dirs, curl, fonts-noto-color-emoji
Suggests: adb, scrcpy
Description: $resumen
$(sed 's/^/ /' <<<"$detalle")
FIN
# Arranca con cada sesión, como hacen los demás servicios de Debian. La que está abierta la ve al volver a entrar.
printf '#!/bin/sh\nset -e\n[ "$1" != configure ] || systemctl --global enable aesy.service || true\n' | install -m 755 /dev/stdin "$deb/DEBIAN/postinst"
printf '#!/bin/sh\nset -e\n[ "$1" = remove ] || exit 0\nsystemctl --global disable aesy.service || true\ndeb-systemd-invoke --user stop aesy.service >/dev/null || true\n' | install -m 755 /dev/stdin "$deb/DEBIAN/prerm"
dpkg-deb --root-owner-group -Zxz --build "$deb" "$salida/aesy_${version}_amd64.deb"

# .rpm
cat >"$arma/aesy.spec" <<FIN
%global __provides_exclude_from ^/usr/lib/aesy/.*\$
%global __requires_exclude ^libwgpu_native\\.so.*\$
%global debug_package %{nil}
%global __strip /bin/true
Name: aesy
Version: $version
Release: 1
Summary: $resumen
License: GPL-3.0-or-later AND OFL-1.1 AND (MIT OR Apache-2.0)
URL: https://github.com/Alejopek/Aesy
Requires(post,preun): systemd
Recommends: vulkan-loader, mesa-vulkan-drivers, xdg-desktop-portal, xdg-user-dirs, curl
%description
$detalle
%install
cp -a "$PWD/$raiz/usr" %{buildroot}/
%post
systemctl --global enable aesy.service || :
%preun
[ \$1 -ne 0 ] || /usr/lib/systemd/systemd-update-helper remove-user-units aesy.service || :
%files
%license /usr/share/licenses/aesy
/usr/bin/aesy
/usr/bin/aesyd
/usr/bin/aesy-ventana
/usr/lib/aesy
/usr/lib/systemd/user/aesy.service
/usr/share/applications/aesy.desktop
/usr/share/icons/hicolor/scalable/apps/aesy.svg
/usr/share/metainfo/io.github.alejopek.aesy.metainfo.xml
FIN
rpmbuild -bb --quiet --target x86_64 --define "_topdir $arma/rpm" --define "_rpmdir $arma/rpm" --define "_build_id_links none" "$arma/aesy.spec"
mv "$arma"/rpm/x86_64/aesy-*.rpm "$salida/aesy-$version-1.x86_64.rpm"

# AppImage: el arranque oficial y, pegado atrás, el árbol comprimido.
app=$arma/app; mkdir "$app"; cp -a "$raiz/usr" "$app/"
install -m 755 paquetes/AppRun "$app/AppRun"
cp "$raiz/usr/share/applications/aesy.desktop" "$raiz/usr/share/icons/hicolor/scalable/apps/aesy.svg" "$app/"; ln -s aesy.svg "$app/.DirIcon"
bajar https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64 \
    2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d "$arma/arranque"
mksquashfs "$app" "$arma/app.squashfs" -quiet -no-progress -root-owned -noappend -comp zstd -b 1M
cat "$arma/arranque" "$arma/app.squashfs" >"$salida/Aesy-$version-x86_64.AppImage"
chmod 755 "$salida/Aesy-$version-x86_64.AppImage"
ls -l "$salida"
