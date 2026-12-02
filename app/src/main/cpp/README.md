# The key's driver

Native code built into the app (`libradiousb.so`), so that the RTL-SDR key plugged into the
phone needs no other app.

| Directory | What | Version | Licence |
|---|---|---|---|
| `libusb/` | [libusb](https://github.com/libusb/libusb) | 1.0.30 (tag `v1.0.30`, commit `87a55632`) | LGPL-2.1-or-later, `libusb/COPYING` |
| `rtl-sdr/` | [librtlsdr of RTL-SDR Blog](https://github.com/rtlsdrblog/rtl-sdr-blog) | `master` at commit `67d4a4ed` (2026-12-02) | GPL-2.0-or-later, `rtl-sdr/COPYING` |
| `radio_usb.c` | The app's glue: opens the key, serves it as rtl_tcp on a loopback port | | GPL-3.0-or-later |

Only the files the Android build needs were copied, unchanged apart from line endings and
the patch below. `libusb/android/config.h` is libusb's own Android configuration.

## The one patch

Android does not let an app list or open USB devices by itself: the app asks `UsbManager`,
gets a file descriptor, and hands it over. librtlsdr has no entry point for that, so
`rtl-sdr/src/librtlsdr.c` and `rtl-sdr/include/rtl-sdr.h` gained one:

```c
int rtlsdr_open_sys_dev(rtlsdr_dev_t **dev, intptr_t sys_dev);
```

`rtlsdr_open()` became a thin wrapper around a shared `rtlsdr_open_common()`; with a system
handle it sets `LIBUSB_OPTION_NO_DEVICE_DISCOVERY`, calls `libusb_wrap_sys_device()` and
skips the enumeration. The lines are marked `Radio app` in the source.

## Updating

`python tools/vendor_usb.py <rtl-sdr-blog checkout> <libusb checkout>` copies the files again,
applies the patch and rewrites `res/xml/rtlsdr_keys.xml` from librtlsdr's table of known keys.
