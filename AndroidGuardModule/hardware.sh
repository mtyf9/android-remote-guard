#!/system/bin/sh
# Sourced by service.sh. Overrides are plain text, never shell commands.
accept_key_source() {
    local node name bus path
    case "$1" in /dev/input/event[0-9]*:) ;; *) return 1 ;; esac
    node=${1%:}
    node="$inputs/${node##*/}"
    [ -r "$node/device/name" ] || return 1
    IFS= read -r name < "$node/device/name" || return 1
    case "$name" in *[Ss][Cc][Rr][Cc][Pp][Yy]*) return 1 ;; esac
    if [ -f "$module/key-devices.txt" ]; then
        grep -Fxq -- "$name" "$module/key-devices.txt"
        return
    fi

    [ -r "$node/device/id/bustype" ] && read -r bus < "$node/device/id/bustype" || bus=
    case "$bus" in 0003|0005) return 1 ;; esac # USB, Bluetooth
    # Some internal power and fingerprint drivers register as virtual input.
    case "$name" in
        qpnp_pon|synaptics_dsx|uinput-goodix|gpio-keys|gpio_keys|pmic_pwrkey|mtk-kpd) return 0 ;;
        *[Vv]irtual*|*[Uu][Ii]nput*) return 1 ;;
    esac
    case "$bus" in ''|0006) return 1 ;; esac
    path=$(readlink -f "$node") || return 1
    case "$path" in */devices/virtual/*|*/usb[0-9]*/*) return 1 ;; */devices/*) return 0 ;; esac
    return 1
}

select_power_nodes() {
    local dir kind entry
    battery="$supply/battery"
    cable=
    if [ ! -r "$battery/status" ] || [ ! -r "$battery/capacity" ]; then
        for dir in "$supply"/*; do
            [ -r "$dir/type" ] && read -r kind < "$dir/type" || continue
            if [ "$kind" = Battery ] && [ -r "$dir/status" ] && [ -r "$dir/capacity" ]; then
                battery=$dir
                break
            fi
        done
    fi
    if [ -f "$module/usb-node.txt" ]; then
        entry=$(cat "$module/usb-node.txt") || return
        case "${entry%/*}" in ''|.|..|*[!a-zA-Z0-9_.-]*) return ;; esac
        case "$entry" in */present|*/online) cable="$supply/$entry" ;; esac
        return
    fi
    # "online" may drop when charging is suspended. Only use it by request.
    for dir in "$supply/usb" "$supply"/*; do
        [ -r "$dir/present" ] || continue
        if [ "$dir" != "$supply/usb" ]; then
            [ -r "$dir/type" ] && read -r kind < "$dir/type" || continue
            case "$kind" in USB|USB_*) ;; *) continue ;; esac
        fi
        read -r entry < "$dir/present" || continue
        case "$entry" in 0|1) cable="$dir/present"; return ;; esac
    done
}
