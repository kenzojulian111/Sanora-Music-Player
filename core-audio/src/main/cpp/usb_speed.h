#pragma once
#include <linux/usb/ch9.h>
#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>
#include <cerrno>
#include <cstddef>

namespace usbfs {
// Positive values are kernel usb_device_speed codes. Negative values preserve errno.
struct Speed {
    int getSpeed, extended, slow;

    constexpr int resolved() const {
        if (getSpeed > 0 && extended > 0 && getSpeed != extended) return USB_SPEED_UNKNOWN;
        const int measured = getSpeed > 0 ? getSpeed : extended;
        // CONNECTINFO.slow=0 covers both Full-Speed and High-Speed.
        if (measured <= 0) return slow == 1 ? USB_SPEED_LOW : USB_SPEED_UNKNOWN;
        if (slow >= 0 && (slow == 1) != (measured == USB_SPEED_LOW)) return USB_SPEED_UNKNOWN;
        return measured;
    }
};

inline Speed readSpeed(int fd) {
    int speed = ioctl(fd, USBDEVFS_GET_SPEED, 0);
    if (speed < 0) speed = -errno;
    usbdevfs_conninfo_ex ex{};
    int extended = ioctl(fd, USBDEVFS_CONNINFO_EX(sizeof(ex)), &ex);
    if (extended < 0) extended = -errno;
    else extended = ex.size >= offsetof(usbdevfs_conninfo_ex, speed) + sizeof(ex.speed)
        ? static_cast<int>(ex.speed) : -EMSGSIZE;
    usbdevfs_connectinfo info{};
    const int slow = ioctl(fd, USBDEVFS_CONNECTINFO, &info) < 0 ? -errno : info.slow;
    return {speed, extended, slow};
}

static_assert(Speed{-ENOTTY, -ENOTTY, 0}.resolved() == USB_SPEED_UNKNOWN);
static_assert(Speed{-ENOTTY, -ENOTTY, 1}.resolved() == USB_SPEED_LOW);
static_assert(Speed{USB_SPEED_FULL, -ENOTTY, 0}.resolved() == USB_SPEED_FULL);
static_assert(Speed{-ENOTTY, USB_SPEED_HIGH, 0}.resolved() == USB_SPEED_HIGH);
static_assert(Speed{USB_SPEED_FULL, USB_SPEED_HIGH, 0}.resolved() == USB_SPEED_UNKNOWN);
} // namespace usbfs
