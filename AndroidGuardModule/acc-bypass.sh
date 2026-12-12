#!/system/bin/sh
# Sourced by ACC after it reads its normal switch and capacity settings.
# Keep ACC as the only owner of the pause/resume and temperature decisions.
guard_select_bypass() {
    local module=/data/adb/modules/devicewatch_keys
    local control=/sys/kernel/debug/pmic-votable/CHG_DISABLE
    local active value suspend device build probe=false
    case "$0" in */acc-bypass.sh|acc-bypass.sh) probe=true ;; esac
    [ "$probe" = true ] || [ "${isAccd:-false}" = true ] || return 0
    device=$(getprop ro.product.device)
    build=$(getprop ro.build.version.incremental)

    if [ "$probe" = true ]; then
        printf 'device=%s build=%s\n' "$device" "$build"
    else
        # Only the tested combination is selected without a device-specific opt-in.
        case "${configVerCode:-}" in ''|*[!0-9]*) return 0 ;; esac
        if [ "$device:$build:$configVerCode" != sagit:V11.0.5.0.PCACNXM:202310160 ]; then
            [ -n "$device" ] && [ "${guardBypassDevice:-}" = "$device" ] || return 0
        fi
    fi
    [ ! -e "$module/disable" ] && [ ! -e "$module/remove" ] || return 1
    [ -r /sys/class/power_supply/battery/input_suspend ] || return 1
    read -r suspend < /sys/class/power_supply/battery/input_suspend || return 1
    [ "$suspend" = 0 ] || return 1
    [ -f "$control/force_active" ] && [ -f "$control/force_val" ] || return 1
    [ -w "$control/force_active" ] && [ -w "$control/force_val" ] || return 1
    read -r active < "$control/force_active" || return 1
    read -r value < "$control/force_val" || return 1
    case "$active:$value" in 0:0|0:1|1:1) ;; *) return 1 ;; esac
    if [ "$probe" = true ]; then
        echo "Control files detected. Read-only probe, bypass operation not verified."
        return 0
    fi

    # Only prepare a request to DISABLE charging. Releasing force_active
    # hands the decision back to the kernel, including its thermal limits.
    if [ "$active:$value" = 0:0 ]; then
        echo 1 > "$control/force_val" || return 0
        read -r value < "$control/force_val" || return 0
    fi
    [ "$value" = 1 ] || return 0
    chargingSwitch=("$control/force_active" 0 1 --)
}

if ! guard_select_bypass && [ "${0##*/}" = acc-bypass.sh ]; then
    echo "Module disabled, input suspended, or control files unavailable/incompatible." >&2
    exit 1
fi
unset -f guard_select_bypass
