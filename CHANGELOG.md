# Changelog

## Unreleased

### Added
- **Settings**: Advanced → "Reset everything…" puts the app back to how it was when installed (key, proxies, alarm, options, recent stations, cache) and starts it again; the favourites and the stations found by the scans are kept unless the box is unticked.

### Fixed
- **More bands**: Next and Previous from the notification or a headset went through every AM favourite whatever its mode, kept the mode being played, and without a favourite started a seek across all of shortwave. They now go through the stations the tab lists, each in its own mode, and seek as the tab's buttons do.
- **RTL-SDR key**: going in or out of direct sampling (across 24 MHz on "More bands") left the tuner on automatic gain with its widest filter while the app still showed the gain chosen: gain and filter are now set again after each switch, and in the right order when FM, AM or DAB+ starts.
- **Webradio**: a stream that ended cleanly a second time (a proxy or a server closing the connection) could leave the station silent with no error for as long as it had played before; the station is now handed to the player anew at each reconnection.
- **Webradio**: with the screen off the phone could fall asleep between a drop and the reconnection; the player now keeps the processor and the Wi-Fi awake while it plays and during the first attempts. After those, it goes on trying every 50 seconds instead of giving up under a message that still said "reconnecting…".
- **AM**: changing the region left the frequency on the grid of the other one (1008 kHz, then 1018, 1028… in the Americas), or outside medium wave; it now goes to the nearest channel of the new grid.
- **Reset everything**: the USB key is closed before the app starts again, and "More bands" goes back to off like every other setting, even when favourites kept from it remain.
- **USB key**: the antenna power (Bias-T) stayed on after the radio stopped, until the key was unplugged; it is now cut when the app lets go of the key, a few seconds after the stop.
- **More bands**: in USB and LSB an empty frequency played its noise at full volume: the level below which the sound stops being raised was under what an 8-bit key can give.
- **DAB+**: the constant a real key adds to its samples could put the receiver one carrier (1 kHz) beside the ensemble, synchronised but reading nothing until the channel was changed. That constant is now taken off, the search for the carriers looks at eight symbols instead of one, and a receiver that reads nothing for a second looks again.
- **DAB+**: a key whose clock is more than 60 ppm off lost the ensemble every few seconds; the timing is now followed twice as far.
- **DAB+**: a block of noise that passed its check could describe a sub-channel lying outside the frame, and choosing its station stopped the receiver on an internal error; such a description is now left aside.
- **FM, AM, DAB+**: a receiver ending on an error at the very moment another started could leave the new one playing while the app showed it stopped, with no way to stop it.
- **FM, AM, DAB+**: the key's clock and the phone's differ a little, and after an hour or so of listening the sound kept in reserve could be used up, every hiccup then being heard; the reserve is now put back each time it runs out.
- **Proxy**: a connection started at the very moment the proxy settings changed could still go out the old way; it is now cut like the others.
- **Webradio**: a "bad gateway" answer (502, 503, 504) from a proxy or a station's front server stopped the station for good; it is now tried again like a dropped connection.
- **Webradio**: a station paused by unplugged headphones, another player or the notification was still shown as playing; it now says "Paused".
- **Webradio**: another app on the phone could still set the player's volume to zero, its speed or its position through the media session; apps the system does not vouch for can now only pause, resume, stop and see what plays.
- **Alarm**: every restart of the phone and every change of its clock or time zone started the whole app in the background, which then asked the station directory, alarm set or not; the alarm is now set again straight from what is saved.
- **Driver app source**: after a call, FM, AM or DAB+ could not start again from the background and the notification stayed on "Paused, resumes after the call"; with this source the radio now simply stops when a call comes.
- **FM**: the "Phone's FM tuner" card could point at any installed app with FM in its name, an internet radio for instance; it now keeps to apps that came with the phone, and no longer slows the opening of the tab.
- **Webradio**: with a proxy on, the station directory was asked on one server only; a second one is tried when it does not answer.

## v0.1.9 — 2026-12-05

### Added
- **More bands**: a new setting, Settings → Advanced → "More bands and modes", turns the AM tab into "More bands": any frequency from 150 kHz to 1.7 GHz (long, medium and short wave, VHF, UHF), in AM, narrow FM (walkie-talkies, repeaters, marine VHF) or single sideband (USB, LSB), with a typed frequency in kHz or MHz, tuning steps from 10 Hz to 25 kHz, the squelch, and favourites that come back in their mode. Not tried on a real signal yet.

### Changed
- **AM**: the AM tab is plain medium-wave radio: the bandwidth, the frequency typed by hand, the squelch and shortwave moved to "More bands". Whoever was using one of them, or had a shortwave favourite, gets "More bands" turned on by the update.

## v0.1.8 — 2026-12-03

### Fixed
- **Proxy**: an address whose host name holds an underscore, or starts or ends with a hyphen, was connected to directly, around the proxy: each route now has its own HTTP client with the proxy written in it. Versions 0.1.5 to 0.1.7 are affected.
- **Proxy**: changing the proxy settings cuts the connections under way, so that a stream already playing connects again the new way instead of keeping its old route; an address being typed is applied once the typing stops.
- **Proxy**: with the direct connection allowed, a network that dropped for a moment made every proxy count as down, and the stream came back without a proxy. Proxies are no longer blamed when the direct route fails too.
- **Proxy**: the station's logo in the playback notification was fetched by the media session with Android's own HTTP stack: directly, around the proxy, and even with "Station logos" off. It now comes the same way as the logos of the list. Versions 0.1.3 to 0.1.7 are affected.
- **Webradio**: only http and https stream addresses are played. A station of the directory, or a playlist, could name a udp, file or content address, which the player opened: a name looked up around the proxy, or a file of the phone read. DASH, SmoothStreaming and RTSP addresses, which crashed the player, are refused too.
- **Webradio**: other apps can still pause, resume and stop the playback (lock screen, headset, car), but no longer make the app play an address of their choosing.
- **USB key and driver app**: a stop asked while the key was being opened (or the USB permission or the driver app waited for) was followed by the station starting anyway, with no notification and nothing to stop it; a web radio started meanwhile was cut. The pending start is now given up.
- **USB key**: the key is let go of after a DAB+ scan that ends by itself and after a reception error, not only after a stop. A station chosen during a scan is no longer stopped when the scan winds up.
- **Alarm**: removing the alarm's station from the favourites left the system alarm set: the phone woke up to play nothing, the switch showed " off\
- **Alarm**: it is set again right after an update of the app, which makes the system forget it, instead of waiting for the app to be opened.
- **DAB+**: a frame found and then refused for its level was left in the buffer, where it could be found and refused again without end, the receiver no longer answering a stop. The demodulator now moves past it.
- **USB key**: the key is served inside the app on a loopback port, which any app of the phone could connect to: to read the samples, drive the tuner, turn the antenna power on, or keep the app out. A client must now send a secret first, which only the app knows.

## v0.1.7 — 2026-12-03

### Added
- **FM and AM**: a squelch slider under the gain, off by default: the sound is muted while the signal is under the level chosen, so there is no hiss between two stations. Each band keeps its own level.
- **FM**: a Mono switch, for less hiss on a weak station.
- **FM and AM**: which stations the seek and the FM scan stop on: all, normal, or the strong ones only.
- **DAB+**: dynamic range compression can be turned off, for the full dynamics. On, as before, the decoder evens out loud and quiet passages when the station sends the data.
- **DAB+**: the line of reception figures under the station can be hidden; it comes back when the signal is lost.

### Changed
- **Settings**: the group is named "DAB+, FM and AM", as the tabs are ordered, and the DAB+ slideshow comes before the FM RDS.

## v0.1.6 — 2026-12-03

### Changed
- **Settings**: five groups that open at a tap (RTL-SDR key, Webradio, FM, AM and DAB+, Alarm, Proxy), each showing what is set in one line when closed: the page no longer needs scrolling to be read.

## v0.1.5 — 2026-12-03

### Added
- **USB key**: the app drives the key plugged into the phone by itself; the "RTL-SDR driver" app is no longer needed. It embeds the RTL-SDR Blog version of librtlsdr (V3, V4, V4L and the other RTL2832U keys) and libusb. Android offers Radio when a key is plugged in. The driver app stays as a third source, "Driver app". Not tried on a real key yet.
- **Proxy**: up to three HTTP and three SOCKS5 proxies. The kind chosen is tried first, in order, then the other kind as a backup; a proxy that does not answer is left alone for five minutes. The route in use shows in Settings, and a notice says when it is not the first choice. A proxy that answers while the station does not is kept.

### Fixed
- **Proxy**: when the proxy did not answer, Android's HTTP stack connected without it, silently: with Tor, a stopped Orbot meant a direct connection. Web traffic now goes through OkHttp, and nothing connects without a proxy unless the new switch "Without a proxy as a last resort" is on (off by default); the app then says so. Affected 0.1.3 and 0.1.4.

### Changed
- **Licence**: the app is now under the GNU General Public License, version 3 or later, instead of MIT. Versions up to 0.1.4 stay under MIT.

## v0.1.4 — 2026-12-02

### Added
- **Alarm**: a webradio favourite starts by itself at a set time, every day or once (Settings, "Alarm" card), at the phone's alarm volume. The app does not have to be open, and the alarm survives a restart of the phone. Nothing rings instead if the station cannot be reached.
- **Webradio**: a cache on the phone. Station logos are kept for a month instead of being fetched at every launch; the list of a search shows at once from its last answer, then refreshes, and still shows without network; the countries and languages of the filters are asked once a week. Settings shows its size and has a Clear button; 23 MB at most.
- **FM**: the station's category from RDS (News, Pop music, Sport…) under its name, in the words of the region.
- **Favourites**: a Favourites button opens them as a list, in Webradio, FM, AM and DAB+, instead of the row of chips; a tap plays, the cross removes.
- **Webradio**: a Recent button lists the last 15 stations listened to (10 seconds at least), kept on the phone; it can be cleared, and turned off in Settings.
- **DAB+ and DAB**: slideshow. The pictures a station sends (cover, logo, programme) show under the station playing, in the notification and on the lock screen; can be turned off in Settings. The demo signal sends one.

## v0.1.3 — 2026-12-02

### Added
- **Webradio**: an optional HTTP or SOCKS5 proxy (Settings, "Webradio" card) for the station directory, the streams and the logos; with SOCKS5 the names are resolved by the proxy, so it works with Tor (Orbot). The RTL-SDR key is always reached directly. No user name or password.

### Changed
- The tabs are in the order Webradio, DAB+, FM, AM.

## v0.1.2 — 2026-12-02

Tried on an emulator this time: webradio, the Settings page, the DAB scan, DAB+ and classic DAB on a synthetic multiplex, the media controls. FM, AM and DAB still wait for their first real RTL-SDR key.

### Added
- **Webradio**: a Filters panel with the genre, any country, the language, a minimum quality and the sort order; the filters are kept between launches. The genres moved from the row under the search into this panel.

### Fixed
- A classic DAB station was labelled "DAB+" in the bar and the notification.

## v0.1.1 — 2026-12-02

Second test version. Nothing added since 0.1.0 has been tried on a real signal either, and FM, AM and DAB still wait for their first real RTL-SDR key: expect bugs, and please report what you run into.

### Added
- **FM**: RDS station name and text (can be turned off in Settings), and a scan of the band that lists the stations found with their names.
- **DAB+**: the station's text (title, artist, programme).
- **Classic DAB**: stations still broadcast in the older format (MPEG Layer II audio, UEP protection) are listed by the scan and played, with their text.
- **FM, AM and DAB+**: previous, stop and next on the notification, the lock screen, headsets and Bluetooth; listening goes on when the app is swiped away, and starts again after a phone call.
- **Webradio**: station logos (can be turned off in Settings), browsing by genre, and reconnection when the stream drops.
- Settings: frequency correction in ppm for keys that are off frequency.
- A Settings page: the source (USB key or network), Bias-T, direct sampling and the region are set in one place instead of on each tab. Gain and AM bandwidth stay next to the tuner.
- Frequencies, gain, Bias-T and the AM options are kept between launches.
- In the Americas, medium wave uses the 10 kHz grid (530–1700 kHz) and FM the 75 µs de-emphasis, from the phone's country or chosen in Settings.
- FM, AM and DAB+ stop for a phone call, another player or unplugged headphones.
- The station directory is looked up among the project's servers instead of a single fixed one.

### Fixed
- A crash when the key or the `rtl_tcp` server refused the connection at once.
- A webradio still playing after the screen was rebuilt had no stop button and kept playing over FM, AM or DAB+.
- On shortwave, the + and − buttons and the seek jumped to medium wave; they now move by 5 kHz.
- On Android 7 to 11, Back stopped FM, AM and DAB+.
- The seek stopped on the edge of a station instead of its frequency.
- DAB+: a scan could list an ensemble a second time on the next channel; a scan stopped half-way lost what it had found; a dropout was followed by about 2 s of extra silence; the sound stayed off after a decoder error; accented capitals in station names came out as spaces.
- The Bias-T switch did nothing while a DAB+ station played; it now applies at once everywhere.
- With the key on the phone, changing a setting while listening asked the driver app for the key without releasing it first.
- The sleep timer's minutes did not count down on screen with a webradio.

## v0.1.0 — 2026-12-02

First test version. FM, AM and DAB+ have not been tried on a real signal yet (DAB+ only on a synthetic multiplex): expect bugs, and please report what you run into.

### Added
- **Webradio**: the radio-browser.info directory, background playback, the current track title.
- **FM** (87.5–108 MHz) through an RTL-SDR key: stereo, de-emphasis, automatic seek.
- **AM**: medium wave on the 9 kHz grid, shortwave up to 30 MHz, three bandwidths.
- **DAB+**: a complete decoder in the app, from the radio signal to the audio, and a scan of the 41 Band III channels.
- The RTL-SDR key is reached over `rtl_tcp`: the "RTL-SDR driver" app on the phone, or a PC on the network.
- A button to open the maker's FM app on phones that have their own tuner.
- For every source: favourites, sleep timer, listening with the screen off, automatic or manual gain, Bias-T.
- Material 3 Expressive interface in English, Android 7.0 and up. The webradio filter follows the phone's country.
- Connection problems with the key or the `rtl_tcp` server are explained in plain words, with what to check.
