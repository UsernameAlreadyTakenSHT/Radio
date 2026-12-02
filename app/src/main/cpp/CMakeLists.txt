cmake_minimum_required(VERSION 3.22.1)
project(radiousb C)

# One library: libusb (LGPL-2.1-or-later), librtlsdr of RTL-SDR Blog (GPL-2.0-or-later) and
# the app's own glue. See README.md in this directory for the versions and the one patch.
add_library(radiousb SHARED
    radio_usb.c
    libusb/libusb/core.c
    libusb/libusb/descriptor.c
    libusb/libusb/hotplug.c
    libusb/libusb/io.c
    libusb/libusb/sync.c
    libusb/libusb/strerror.c
    libusb/libusb/os/linux_usbfs.c
    libusb/libusb/os/linux_netlink.c
    libusb/libusb/os/events_posix.c
    libusb/libusb/os/threads_posix.c
    rtl-sdr/src/librtlsdr.c
    rtl-sdr/src/tuner_e4k.c
    rtl-sdr/src/tuner_fc0012.c
    rtl-sdr/src/tuner_fc0013.c
    rtl-sdr/src/tuner_fc2580.c
    rtl-sdr/src/tuner_r82xx.c
)

target_include_directories(radiousb PRIVATE
    libusb/android
    libusb/libusb
    libusb/libusb/os
    rtl-sdr/include
)

# rtlsdr_STATIC: the library's functions are not exported, only the JNI entry points are.
# DETACH_KERNEL_DRIVER: a phone whose kernel claims the key as a TV receiver lets go of it.
target_compile_definitions(radiousb PRIVATE rtlsdr_STATIC DETACH_KERNEL_DRIVER)
target_compile_options(radiousb PRIVATE -fvisibility=hidden -pthread -w)
set_source_files_properties(radio_usb.c PROPERTIES COMPILE_OPTIONS "-Wall;-Wextra")

target_link_libraries(radiousb PRIVATE log)
