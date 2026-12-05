> [!CAUTION]
> **NOT TESTED YET.** FM, AM and DAB+ have never been tried with a real RTL-SDR key or a real signal: only the webradio has been used for real. Expect things not to work.

<img src="branding/logo.svg" width="96" align="right" alt="">

# Radio

> [!WARNING]
> For transparency: this project is developed with the help of AI (Claude Code). Review the code accordingly before relying on it.

> [!NOTE]
> Personal project, still in testing: releases are published on GitHub. DAB+ has only been checked on a synthetic signal so far: expect bugs on a real multiplex, and please report anything you run into. See [CHANGELOG.md](CHANGELOG.md) for what changed in each version.

Android radio app (Android 7.0 and up, Material 3 Expressive UI): webradio, and FM / AM / DAB+ through an RTL-SDR USB key.

<a href="https://github.com/UsernameAlreadyTakenSHT/Radio/releases/latest"><img src="branding/get-it-on-github.png" alt="Get it on GitHub" height="55"></a>
<a href="https://apps.obtainium.imranr.dev/redirect.html?r=obtainium%3A%2F%2Fadd%2Fhttps%3A%2F%2Fgithub.com%2FUsernameAlreadyTakenSHT%2FRadio"><img src="branding/get-it-on-obtainium.png" alt="Get it on Obtainium" height="55"></a>

## Features

- **Webradio**: [radio-browser.info](https://www.radio-browser.info) directory, filters (genre, country, language, quality, sort order), station logos, background playback (Media3), current track title, reconnection when the stream drops, recent stations, alarm that starts a favourite, optional HTTP and SOCKS5 proxies (up to three of each, tried in order when one does not answer; never a connection without a proxy unless allowed), cache of logos and station lists.
- **FM** (87.5–108 MHz): stereo (loop locked on the 19 kHz pilot), 50 µs de-emphasis (75 µs in the Americas), automatic seek ⏮ ⏭, RDS station name and text, scan of the band.
- **AM**: medium wave on the 9 kHz grid (10 kHz in the Americas), automatic seek.
- **More bands** (Settings → Advanced, off by default): the AM tab becomes "More bands" and tunes anywhere from 150 kHz to 1.7 GHz — long, medium and short wave, VHF, UHF — in AM (3 / 5 / 8 kHz), narrow FM, and single sideband (USB, LSB), with a typed frequency, steps from 10 Hz to 25 kHz, a squelch and favourites that remember their mode. Analogue voice only: digital and encrypted transmissions are not decoded. Under 24 MHz an RTL-SDR Blog V3 samples the antenna directly and a V4 uses its built-in converter.
- **DAB+ and classic DAB**: complete decoder in Kotlin (`dab/`) — OFDM mode I sync, DQPSK, Viterbi, FIC (ensemble and station names), time de-interleaving, EEP and UEP protection, dynamic label (title, artist), slideshow (the pictures stations send: cover, logo). DAB+: superframes (firecode, Reed-Solomon), HE-AAC v1/v2 or AAC-LC audio through Android's decoder. Classic DAB: MPEG Layer II audio at 48 or 24 kHz, decoded in Kotlin. Scan of the 41 Band III channels.
- **Phone's own FM tuner**: on phones that have one, a button opens the maker's FM app (Android offers no public API to drive it).

For every source: favourites, sleep timer, listening with the screen off or the app swiped away (foreground service), previous / stop / next from the notification, the lock screen and headsets, resume after a call, automatic or manual gain, Bias-T, frequency correction. The key and the region are set on the Settings page.

## RTL-SDR key

1. **On the phone, "USB key"**: the app drives the key itself, with the RTL-SDR Blog version of librtlsdr built into it (V3, V4 and V4L, and the other RTL2832U keys). Plug the key in, with a USB OTG adapter if needed; Android asks once whether Radio may use it. Not tried on a real key yet.
2. **On the phone, "Driver app"**: the "RTL-SDR driver" app (`marto.rtl_tcp_andro`) opens the key and serves `rtl_tcp` on `127.0.0.1:14423`; to try if "USB key" fails.
3. **On a PC** on the network, with the RTL-SDR Blog drivers: `rtl_tcp -a 0.0.0.0 -p 1234`, then the PC's address in Settings, "Source" card.

## Trying it without a key (emulator)

```
set DAB_DEMO_IQ=%TEMP%\dab-demo.iq
gradlew testDebugUnitTest --tests "*DemoSignal*"
python tools/fake_rtl_tcp.py %TEMP%\dab-demo.iq --only 220352000
```

In the app: Settings → Source "Network", address `10.0.2.2`, port `1234`, then DAB+ → Scan. "Ensemble Démo" shows up on channel 11C with 4 stations: three DAB+ (audio: AAC-LC silence; "Démo Musique" sends a slideshow picture and a title) and one classic DAB playing test tones.

## Not yet validated on a real signal

DAB+ has only been tested on the synthetic signal: the first real listening will tell whether the standard's conventions are read correctly. The direction of time de-interleaving is detected automatically (3 variants, chosen by the firecode, or by the audio frames' CRC for classic DAB). The MPEG Layer II decoder itself gives the same samples as ffmpeg's on real files.

## Privacy

Radio collects nothing: no analytics, no ads, no trackers. FM, AM and DAB+ are demodulated on the phone. The network is used only for webradio (the radio-browser.info directory, the streams you play and, unless turned off in Settings, the logos fetched from the stations' own sites) and for an `rtl_tcp` server you choose. Favourites, recent stations and settings stay on the device, and so does the cache of logos and station lists, which Settings can clear.

## Build

```
set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr
gradlew assembleDebug testDebugUnitTest
```

`DabTest` runs a synthetic DAB+ ensemble (transmitter `DabTransmitter`: FIC, superframes, interleaving, OFDM, noise, 2.3 kHz offset) through the receiver and checks labels and audio frames. `DspTest` covers FM mono/stereo and AM, `BandsTest` narrow FM and single sideband (the other sideband rejected), `RdsTest` an FM signal carrying RDS, `PadTest` the DAB+ dynamic label, `Mp2Test` the MPEG Layer II decoder against files encoded and decoded by ffmpeg.

## Credits & Licensing

- **Logo icon**: broadcast tower from [Tabler Icons](https://github.com/tabler/tabler-icons) (`building-broadcast-tower-filled`), MIT License.
- **Webradio directory**: [radio-browser.info](https://www.radio-browser.info), a free community database.
- **MPEG Layer II decoder** (`dab/Mp2.kt`): Kotlin port, altered, of [kjmp2](https://keyj.emphy.de/kjmp2/) by Martin J. Fiedler, zlib license.
- **Key driver** (`app/src/main/cpp`): [librtlsdr of RTL-SDR Blog](https://github.com/rtlsdrblog/rtl-sdr-blog) and [libusb](https://github.com/libusb/libusb), built from their sources; versions and the one patch in [`app/src/main/cpp/README.md`](app/src/main/cpp/README.md).

### Open-source licenses

| Library | Copyright | License |
|---|---|---|
| [AndroidX / Jetpack Compose](https://developer.android.com/jetpack) (Material 3, Lifecycle) | The Android Open Source Project | Apache-2.0 |
| [AndroidX Media3](https://github.com/androidx/media) (ExoPlayer, HLS, session) | The Android Open Source Project | Apache-2.0 |
| [Kotlin & kotlinx](https://github.com/JetBrains/kotlin) (coroutines) | JetBrains s.r.o. and Kotlin contributors | Apache-2.0 |
| [librtlsdr (RTL-SDR Blog)](https://github.com/rtlsdrblog/rtl-sdr-blog) | Steve Markgraf, Dimitri Stolnikov, Osmocom and RTL-SDR Blog contributors | GPL-2.0-or-later |
| [OkHttp](https://github.com/square/okhttp) and [Okio](https://github.com/square/okio) | Square, Inc. | Apache-2.0 |
| [libusb](https://github.com/libusb/libusb) | The libusb contributors | LGPL-2.1-or-later |

Copyright (C) 2026 UsernameAlreadyTakenSHT

This program is free software: you can redistribute it and/or modify it under the terms of the [GNU General Public License](LICENSE) as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version. It is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.

Versions up to 0.1.4 were released under the MIT License.
