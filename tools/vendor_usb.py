"""Copies libusb and librtlsdr into app/src/main/cpp and applies the Android opening patch."""
import os
import re
import shutil
import sys

rtl, usb = sys.argv[1], sys.argv[2]
dest = "app/src/main/cpp"


def copy(src_root, rel, to):
    target = os.path.join(dest, to, rel)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    data = open(os.path.join(src_root, rel), "rb").read().replace(b"\r\n", b"\n")
    open(target, "wb").write(data)


for f in ["COPYING", "AUTHORS",
          "libusb/core.c", "libusb/descriptor.c", "libusb/hotplug.c", "libusb/io.c", "libusb/sync.c", "libusb/strerror.c",
          "libusb/libusb.h", "libusb/libusbi.h", "libusb/version.h", "libusb/version_nano.h",
          "libusb/os/linux_usbfs.c", "libusb/os/linux_usbfs.h", "libusb/os/linux_netlink.c",
          "libusb/os/events_posix.c", "libusb/os/events_posix.h", "libusb/os/threads_posix.c", "libusb/os/threads_posix.h",
          "android/config.h"]:
    copy(usb, f, "libusb")

for f in ["COPYING", "AUTHORS", "src/librtlsdr.c",
          "src/tuner_e4k.c", "src/tuner_fc0012.c", "src/tuner_fc0013.c", "src/tuner_fc2580.c", "src/tuner_r82xx.c",
          "include/reg_field.h", "include/rtl-sdr.h", "include/rtl-sdr_export.h", "include/rtlsdr_i2c.h",
          "include/tuner_e4k.h", "include/tuner_fc0012.h", "include/tuner_fc0013.h", "include/tuner_fc2580.h",
          "include/tuner_r82xx.h"]:
    copy(rtl, f, "rtl-sdr")


def edit(path, pairs):
    s = open(path, encoding="utf-8").read()
    for old, new in pairs:
        assert s.count(old) == 1, (path, old[:60], s.count(old))
        s = s.replace(old, new)
    open(path, "w", encoding="utf-8", newline="\n").write(s)


edit(dest + "/rtl-sdr/src/librtlsdr.c", [
    ("int rtlsdr_open(rtlsdr_dev_t **out_dev, uint32_t index)\n{\n",
     "/* Radio app: rtlsdr_open() and rtlsdr_open_sys_dev() share this body. */\n"
     "static int rtlsdr_open_common(rtlsdr_dev_t **out_dev, uint32_t index, int use_sys_dev, intptr_t sys_dev)\n{\n"),
    ("\tr = libusb_init(&dev->ctx);\n\tif(r < 0){\n\t\tfree(dev);\n\t\treturn -1;\n\t}\n\n\tdev->dev_lost = 1;\n\n"
     "\tcnt = libusb_get_device_list(dev->ctx, &list);\n",
     "\t/* Radio app: Android hands over an open device; there is nothing to enumerate. */\n"
     "\tif (use_sys_dev)\n\t\tlibusb_set_option(NULL, LIBUSB_OPTION_NO_DEVICE_DISCOVERY);\n\n"
     "\tr = libusb_init(&dev->ctx);\n\tif(r < 0){\n\t\tfree(dev);\n\t\treturn -1;\n\t}\n\n\tdev->dev_lost = 1;\n\n"
     "\tif (use_sys_dev) {\n\t\tr = libusb_wrap_sys_device(dev->ctx, sys_dev, &dev->devh);\n"
     "\t\tif (r < 0) {\n\t\t\tfprintf(stderr, \"usb_wrap_sys_device error %d\\n\", r);\n\t\t\tgoto err;\n\t\t}\n"
     "\t\tgoto opened;\n\t}\n\n"
     "\tcnt = libusb_get_device_list(dev->ctx, &list);\n"),
    ("\tlibusb_free_device_list(list, 1);\n\n\tif (libusb_kernel_driver_active(dev->devh, 0) == 1) {\n",
     "\tlibusb_free_device_list(list, 1);\n\nopened:\n\tif (libusb_kernel_driver_active(dev->devh, 0) == 1) {\n"),
    ("\nint rtlsdr_close(rtlsdr_dev_t *dev)\n{\n",
     "\nint rtlsdr_open(rtlsdr_dev_t **out_dev, uint32_t index)\n{\n\treturn rtlsdr_open_common(out_dev, index, 0, 0);\n}\n\n"
     "/* Radio app: opens the device behind a file descriptor from Android's UsbDeviceConnection. */\n"
     "int rtlsdr_open_sys_dev(rtlsdr_dev_t **out_dev, intptr_t sys_dev)\n{\n\treturn rtlsdr_open_common(out_dev, 0, 1, sys_dev);\n}\n"
     "\nint rtlsdr_close(rtlsdr_dev_t *dev)\n{\n"),
])
edit(dest + "/rtl-sdr/include/rtl-sdr.h", [
    ("RTLSDR_API int rtlsdr_open(rtlsdr_dev_t **dev, uint32_t index);\n",
     "RTLSDR_API int rtlsdr_open(rtlsdr_dev_t **dev, uint32_t index);\n\n"
     "/*!\n * Radio app addition: open the device behind a system handle, on Android the file\n"
     " * descriptor of a UsbDeviceConnection. The descriptor stays owned by the caller.\n */\n"
     "RTLSDR_API int rtlsdr_open_sys_dev(rtlsdr_dev_t **dev, intptr_t sys_dev);\n"),
])

# The keys librtlsdr knows, for the USB filter and the Kotlin side.
src = open(dest + "/rtl-sdr/src/librtlsdr.c", encoding="utf-8").read()
table = src[src.index("static rtlsdr_dongle_t known_devices[]"):]
table = table[:table.index("};")]
ids = sorted({(int(v, 16), int(p, 16)) for v, p in re.findall(r"\{\s*0x([0-9a-fA-F]+),\s*0x([0-9a-fA-F]+),", table)})
assert len(ids) > 20, len(ids)
os.makedirs("app/src/main/res/xml", exist_ok=True)
with open("app/src/main/res/xml/rtlsdr_keys.xml", "w", encoding="utf-8", newline="\n") as f:
    f.write('<?xml version="1.0" encoding="utf-8"?>\n<!-- The keys librtlsdr drives (its known_devices table); decimal, as Android wants. -->\n<resources>\n')
    for v, p in ids:
        f.write(f'    <usb-device vendor-id="{v}" product-id="{p}" />\n')
    f.write("</resources>\n")
print(len(ids), "keys;", "0bda:2838" , (0x0bda, 0x2838) in ids)
