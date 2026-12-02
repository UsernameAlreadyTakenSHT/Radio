# Changelog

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
