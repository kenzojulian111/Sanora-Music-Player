# MagosVox/libuac

| Field | Value |
|---|---|
| Upstream | https://github.com/MagosVox/libuac |
| Branch | `main` |
| Commit | [71d82fd14a1a93d28b0807c5744dfe901df9cf21](https://github.com/MagosVox/libuac/tree/71d82fd14a1a93d28b0807c5744dfe901df9cf21) |
| Retrieved and imported | 2026-12-25 |
| Copyright | Copyright (C) 2026 MagosVox |
| Upstream license | [MPL-2.0](LICENSE) |
| Imported sources | [packet_sizer.h](native/src/packet_sizer.h), [packet_sizer.cpp](native/src/packet_sizer.cpp), [feedback.h](native/src/feedback.h), [feedback.cpp](native/src/feedback.cpp) |

## Changes for SONORA

All four files keep their upstream paths, original notices and implementation. SONORA added provenance and license comments only. [LICENSE](LICENSE) and [NOTICE](NOTICE) are unchanged. The Gradle wrapper mentioned in the upstream notice is outside this import.

The complete covered source is in [native/src](native/src). SONORA distributes these files under MPL-2.0 and additionally offers them under [GPL-3.0](../../../LICENSE) as part of the combined work under MPL section 3.3. Recipients may redistribute them under either license. Keep these notices and provide the corresponding source with distributions.

## Tests

The Android build compiles both implementations into the standalone `sonora_uac_tests` executable. The tests use synthetic input and perform no USB I/O. Starting in U4, the app links `packet_sizer.cpp` into `sonora_native` for the 440 Hz test on Full-Speed USB. U7 also uses it for FLAC playback and for the `sonora_core_tests --usb-music` integration test. From U10, `sonora_native` also links `feedback.cpp` for explicit feedback on eligible asynchronous UAC1 streams. The usbfs IN queue, validation and timeout handling are SONORA code. SONORA uses Android `UsbDeviceConnection` and native usbfs. No upstream transport, JNI, Kotlin, build scripts or libusb were imported.

To run the same [tests](../../src/test/cpp/uac_math_tests.cpp) on a host with a C++17 compiler, run these commands from the repository root.

~~~sh
uac=core-audio/third_party/MagosVox-libuac/native/src
mkdir -p core-audio/build/uac-host
c++ -std=c++17 -I"$uac" core-audio/src/test/cpp/uac_math_tests.cpp \
    "$uac/packet_sizer.cpp" "$uac/feedback.cpp" -o core-audio/build/uac-host/sonora_uac_tests
core-audio/build/uac-host/sonora_uac_tests
~~~
