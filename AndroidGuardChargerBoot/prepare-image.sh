#!/system/bin/sh
# Run from a private staging directory on the target phone. Only read boot.
set -eu
umask 077
fail() { echo "$*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || fail "Run through an authorized root shell."
[ "$(getprop ro.product.device)" = sagit ] &&
    [ "$(getprop ro.build.version.sdk)" = 28 ] &&
    [ "$(getprop ro.build.version.incremental)" = V11.0.5.0.PCACNXM ] ||
    fail "Expected sagit, Android 9, MIUI V11.0.5.0.PCACNXM."

stage=$(cd "$(dirname "$0")" && pwd)
magiskboot=/data/adb/magisk/magiskboot
source=/dev/block/bootdevice/by-name/boot
if [ -f "$stage/input.img" ]; then source="$stage/input.img"; fi
[ -x "$magiskboot" ] && [ -r "$source" ] || fail "Missing magiskboot or source image."
[ -f "$stage/charger.rc" ] && [ -x "$stage/sagit-charge-start" ] ||
    fail "Stage charger.rc and the executable helper first."
"$stage/sagit-charge-start" --check

# A fresh directory prevents replacing a previous backup or using stale output.
cd "$stage"
mkdir images || fail "Use a fresh staging directory."
cd images
cat "$source" > original.img
source_sum=$(sha256sum "$source")
backup_sum=$(sha256sum original.img)
[ "${source_sum%% *}" = "${backup_sum%% *}" ] || fail "Backup verification failed."

mkdir unpack
cd unpack
"$magiskboot" unpack ../original.img
"$magiskboot" cpio ramdisk.cpio "extract init.rc init.rc"
init_sum=$(sha256sum init.rc)
[ "${init_sum%% *}" = 1cea253fdbb63d5ab339add4bb106703df59f980e8a48098769505d3bd63981d ] ||
    fail "Unrecognized or already modified init.rc. No candidate created."
printf '\n' >> init.rc
cat "$stage/charger.rc" >> init.rc
# Use relative paths for cpio commands, including when the staging path has spaces.
cp "$stage/sagit-charge-start" ./helper
"$magiskboot" cpio ramdisk.cpio "add 0750 init.rc init.rc" "add 0750 sagit-charge-start helper"
"$magiskboot" repack ../original.img ../candidate.tmp
cd ..
mv candidate.tmp candidate.img
sha256sum original.img candidate.img
# Allow the USB shell to pull just the two finished images from the private stage.
chown 2000:2000 original.img candidate.img .
