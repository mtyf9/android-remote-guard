#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <sys/reboot.h>
#include <sys/system_properties.h>
#include <sys/timerfd.h>

static int number(const char *path) {
    FILE *f = fopen(path, "r");
    if (!f) return -1;
    int value;
    if (fscanf(f, "%d", &value) != 1) value = -1;
    fclose(f);
    return value;
}

static int ready(void) {
    int usb = number("/sys/class/power_supply/usb/present");
    if (usb < 0) usb = number("/sys/class/power_supply/usb/online");
    int level = number("/sys/class/power_supply/battery/capacity");
    return usb == 1 && level >= 10 && level <= 100;
}

static void wait_for_sample(int seconds) {
    int fd = timerfd_create(CLOCK_BOOTTIME_ALARM, TFD_CLOEXEC);
    if (fd >= 0) {
        struct itimerspec timer = {0};
        timer.it_value.tv_sec = seconds;
        unsigned long long expirations;
        if (!timerfd_settime(fd, 0, &timer, NULL) &&
            read(fd, &expirations, sizeof(expirations)) == sizeof(expirations)) {
            close(fd);
            return;
        }
        close(fd);
    }
    sleep(seconds);
}

int main(int argc, char **argv) {
    char mode[PROP_VALUE_MAX] = {0};
    __system_property_get("ro.bootmode", mode);
    if (argc == 2 && !strcmp(argv[1], "--check")) {
        printf("mode=%s usb=%d level=%d ready=%d\n", mode,
               number("/sys/class/power_supply/usb/present"),
               number("/sys/class/power_supply/battery/capacity"), ready());
        return 0;
    }
    if (argc != 1 || strcmp(mode, "charger")) return 0;
    for (;;) {
        if (ready()) {
            wait_for_sample(3);
            if (ready()) {
                return reboot(RB_AUTOBOOT) < 0;
            }
        }
        wait_for_sample(30);
    }
}
