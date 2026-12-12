#!/system/bin/sh
module=${0%/*}
inputs=/sys/class/input
supply=/sys/class/power_supply
. "$module/hardware.sh"

until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 3; done
until [ "$(getprop sys.user.0.ce_available)" = true ]; do sleep 3; done
am start-foreground-service -n local.devicewatch.guard/.Guard >/dev/null

report() {
    am broadcast --receiver-foreground --user 0 -n local.devicewatch.guard/.Keys --es event "$1" --el occurred_ms "$(date +%s%3N)" --el kernel_us "${2:-0}" >/dev/null
}

watch_keys() {
    while :; do
        # A terminal makes getevent flush each newline even when no other input follows.
        # Magisk boot services may lack SHELL. BusyBox script needs an absolute path.
        SHELL=/system/bin/sh /data/adb/magisk/busybox script -q -c 'stty -onlcr; exec /system/bin/getevent -t 2>/dev/null' /dev/null |
        while IFS= read -r line; do
            case "$line" in *": 0001 "*" 00000001") ;; *) continue ;; esac
            clock=${line%%]*}
            clock=${clock#*[}
            set -- $clock
            clock=$1
            set -- ${line#*]}
            source=$1 type=$2 code=$3 value=$4
            [ "$type:$value" = '0001:00000001' ] || continue
            case "$code" in
                0074) event=power ;;
                0066) event=home ;;
                009e) event=back ;;
                008b|0244) event=menu ;;
                *) continue ;;
            esac
            # Check only actual key-down events, including devices added after boot.
            accept_key_source "$source" || continue
            report "$event" "${clock%.*}${clock#*.}"
        done
        sleep 2
    done
}

watch_keys &
select_power_nodes
control=/sys/kernel/debug/pmic-votable/CHG_DISABLE
history=/data/adb/devicewatch-history
umask 077
mkdir -p "$history"
printf 'battery=%s\nusb=%s\n' "$battery" "${cable:-unavailable}" > "$history/hardware.log"
last_sample=
last_present=
last_hint=
while :; do
    present=unknown
    if [ -r "$cable" ] && read -r present < "$cable"; then
        case "$present" in
            0|1)
                case "$last_present:$present" in
                    1:0) report unplug ;;
                    0:1) report plug ;;
                esac
                last_present=$present
                ;;
        esac
    fi
    [ -r "$battery/capacity" ] && read -r level < "$battery/capacity" || level=unknown
    [ -r "$battery/status" ] && read -r status < "$battery/status" || status=unknown
    [ -r "$battery/input_suspend" ] && read -r suspended < "$battery/input_suspend" || suspended=unknown
    hint=normal
    if [ "$suspended" = 1 ]; then
        hint=suspended
    elif [ "$present:$suspended:$status" = "1:0:Not charging" ] &&
         [ -r "$control/force_active" ] && [ -r "$control/force_val" ] &&
         read -r active < "$control/force_active" && read -r value < "$control/force_val" &&
         [ "$active:$value" = 1:1 ]; then
        hint=bypass
    fi
    if [ "$hint" != "$last_hint" ]; then
        am broadcast --receiver-foreground --user 0 -n local.devicewatch.guard/.Keys -a local.devicewatch.guard.POWER_HINT \
            --es hint "$hint" >/dev/null && last_hint=$hint
    fi
    sample="usb=$present battery=$level status=$status suspend=$suspended hint=$hint"
    if [ "$sample" != "$last_sample" ]; then
        log="$history/charge.log"
        if [ -f "$log" ] && [ "$(wc -c < "$log")" -gt 262144 ]; then
            mv "$log" "$log.1"
        fi
        echo "$(date '+%Y-%m-%d %H:%M:%S') $sample" >> "$log"
        last_sample=$sample
    fi
    sleep 1
done
