# Embrith · Embers Reborn | Customized Android System for Kindle

---

<div class="readme-lang"><b>English</b> | <a href="README.md">简体中文</a></div>

<table class="readme-header">
<tr>
<td valign="middle"><img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/logos/embrith_logo_horizontal.png" height="80" alt="Embrith"></td>
<td valign="middle">Project name origin: Embers and Rebirth<br><br>✨✨ The spark lives on, rising anew from the embers. ✨✨</td>
<td valign="middle"><a href="https://yunshuangxiao.github.io/embrith/"><img src="https://img.shields.io/badge/docs-online-blue?cacheSeconds=3600" alt="Docs"></a> <a href="LICENSE"><img src="https://img.shields.io/github/license/yunshuangxiao/embrith?cacheSeconds=3600" alt="License"></a><br><br>[ <a href="https://yunshuangxiao.github.io/embrith/"><b>Homepage</b></a> ] [ <a href="https://github.com/yunshuangxiao/embrith"><b>Source Code</b></a> ] [ <a href="https://github.com/yunshuangxiao/embrith/issues"><b>Report A Bug</b></a> ] [ <a href="https://github.com/yunshuangxiao/embrith/discussions"><b>Discussions</b></a> ]</td>
</tr>
</table>

Runs a self-built Android 7.1.2 container on a jailbroken Kindle, turning the E Ink screen into an Android device that can install APKs and is also good for reading.

- **Android base:** Android 7.1.2_r36 (core_minimal)
- **Test device:** Kindle Paperwhite 6 (MT8512, 32-bit armv7l, approximately 980 MB RAM, 1272x1696 grayscale E Ink display, **jailbroken**)
- **Device firmware:** 5.20.1

---

## Features

### Install and Run Android Apps

- A self-built Android 7.1.2 container; install any APK from Kindle storage.
- Optional dex2oat compilation to speed up app startup (memory-intensive; one app at a time).
- Selected Kindle folders can be shared read-only into Android (`/data/media/0/Kindle`). The whole storage cannot be shared; pick a folder inside it.
- Files can be transferred to a computer over MTP while Embrith is running.
- Newer web engine (Chromium 119).

<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_system_advanced.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/usb_connected.png" width="31%">
</p>

### Launcher, Library and Reading

- Minimalist launcher: app grid, widgets (daily / weekly screen time, image display, text display, clock, app shortcuts, quick buttons), and a Kindle-style status bar.
- Clock widget: several dial styles (plain, numbers 1-12, roman, minimal, dots) and a digital clock, with a choice of time zone.
- Bottom bar pages can be chosen and reordered: Stats / Check-in / Overview / Home / Reading / Library / Settings.
- Library: only the folders you choose are shown; cover grid (turned page by page) or list view, columns per row / rows per screen, book title shown when there is no cover, sorting (including reverse order and folders first) and grouping, clear recent history, clear cover cache.
- Reading page: shows the book you are reading and recent books; tap a cover to continue reading; recent books fill as many whole rows of covers as the screen holds.
- Book panel: long-press a book to see its cover and properties, edit the properties, reset its cache or cover; from recent reading you can also remove the record.
- Home and settings widgets are laid out in slots: several sizes (full screen, full-width strip, half-screen column, half-width and others), with the count of each size and their order adjustable; quick-button widgets are available.
- Supported formats: txt, epub, mobi, azw, azw3, kfx (DRM-free only); comics in cbz and cbt (including epub / mobi / azw3 books made of image pages). cbr and cb7 files are listed in the library but cannot be opened yet; convert them to cbz first; pdf (encrypted files are not supported).
- Chapters: epub books are split by their table of contents (including anchors inside one file), falling back to heading lines in the text when the table is too short; txt chapter headings are detected automatically (Chinese chapter words, chapter / part, numbered lines, layout), or set your own regular expression in Settings > Library.
- Reading: blanks at the start of a paragraph no longer add up; the indent set in the settings is used instead.
- Reading menu: all formats share one menu (contents, jump to a position, layout, margins, bookmarks). Contents entries can be added, renamed and deleted; the book file is not changed. Layout preferences are kept per format (a default and custom ones; apply, overwrite or rename them under Preferences), and changes are saved to the book.
- Text layout: font, size, line spacing, first-line indent, margins, paragraph and heading spacing, and an option to remove the original paragraph spacing; very long txt chapters are laid out in parts (a percentage is shown), and the table of contents has two levels.
- PDF: original pages or reflow, separate cropping for odd and even pages, adjustable margins for reflowed text, with linked top/bottom or left/right margins; contents from the PDF bookmarks; footnotes can be hidden in reflow (pages with a text layer only).
- Furthest position: kept separately from the current one; you can jump to it or reset it.

<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/home_slots.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/overview.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/library_folders.png" width="31%">
</p>
<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/library_books.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/reading_now.png" width="31%">
</p>
<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_library.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_library_txt.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/library_folder_tools.png" width="31%">
</p>
<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/reader_toc.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/reader_layout.png" width="31%">
</p>

### Personalization

- Bottom bar pages and their order can be adjusted. The widget areas of the home and settings home pages are laid out in the slot editor: pick a widget, then tap a cell in the preview; tap a placed widget to move it.
- Library location, page layout, sort order, page margins and bar margin can be set separately.
- Home wallpaper and lock screen image: plain white, a single image from Kindle, or a random image from the Embrith wallpaper folder; fade level and folder switching time are adjustable; the picture list shows small previews.

<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/widget_slot_editor.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/widget_slot_editor_pending.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_wallpaper.png" width="31%">
</p>
<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_personalization.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_home_widgets.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_personalization_bottom_bar.png" width="31%">
</p>

### Reading Stats and Check-in

- Overview: recent reading, today's goal (reading time / app time), and a summary of the last 7 days (total and daily average time, best day, days read, books read and finished, and more).
- Check-in: total days / longest streak / current streak, calendar view, adjustable daily goal, and a monthly bar chart at the bottom showing the number of successful check-in days per month.
- Stats: monthly calendar heat map, tap a day to see time per app, and reading time for the week / month / year, plus a yearly summary (days read, daily average, books finished, longest streak, top month and more).

<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/stats_calendar.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/stats_day_detail.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/checkin.png" width="31%">
</p>

### Touch and Gestures

- Fixed gestures: swipe down from the right half of the top edge = pull-down panel; swipe up from the left half of the bottom edge = Home; swipe up from the right half of the bottom edge = Back; press and hold the top-left corner for 3 seconds = restart / exit menu (restart Embrith, exit Embrith, restart Kindle, or open Settings; Embrith still exits if Android does not answer); press two opposite corners at the same time = screenshot.
- Configurable gestures: one-finger and two-finger taps and swipes. Gestures and buttons share one set of actions: refresh screen (clear ghosting), invert colors, Back, Home, frontlight (toggle / set / up / down), color temperature (set / warmer / cooler), Wi-Fi toggle, open status bar, open settings, sleep, screenshot, previous page, next page, switch app (recent tasks) and more. Swipe gestures also offer adjust frontlight brightness / adjust color temperature, for a two-finger swipe up or down (left or right half) and a one-finger swipe up or down along the left or right edge; the level follows the fingers while they move, and the amount grows with the distance.
- One-tap restore of the default gestures.
- Quick buttons (the custom buttons of the pull-down panel and the settings home widgets share one set of actions): choose actions such as frontlight (set / up / down / toggle), warmth, Wi-Fi, Bluetooth, airplane mode, invert colors, refresh, screenshot, sleep, restart and eject USB; actions with a value take a number, and toggles show their state; the floating page buttons can be dragged to a new place.
- Soft keyboard: an edit row (select, select all, copy, cut, paste, hide the keyboard); candidates page forward and back.

<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_gestures.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/pulldown_panel.png" width="31%">
</p>

### Display and Refresh

- Display size, system font (choose a ttf / otf file from Kindle), and font size.
- Color temperature, invert colors, global contrast, dithering.
- Reading background filter: for selected apps, filters background patterns / colors to pure white, with an adjustable threshold.
- Partial refresh, automatic full-screen refresh, configurable page-turn animation step, page-turn animation can be disabled for specific apps, full-screen redraw.

<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_display.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_display_effects.png" width="31%">
</p>

### Networking and Connectivity

- Connect to new Wi-Fi networks from within the system, and connect to paired Bluetooth devices.
- DNS presets (Automatic / Alibaba / Tencent / Google / Custom).
- SSH (built-in dropbear, password and public-key login) and SFTP (OpenSSH sftp-server), with a Kindle-side SSH page and session cleanup. The Embrith and KOReader sources can be enabled at the same time on different ports. A Booklet launch script lets you enable SSH without starting Embrith.
- LAN file sharing (Settings > Network > Embrith sharing): connect a phone or computer to the same Wi-Fi, scan the QR code on the Kindle, and upload, download, create folders, move and delete files in the Kindle storage from a browser (the system folder is excluded). The password in the address can be set by the user. It uses plain HTTP without encryption, so use it only on a trusted network; it turns itself off after a while without requests, on sleep and when Embrith exits. The page has separate phone and computer layouts.
- MTP connection; eject the connection to resume normal use. While MTP is connected, Embrith cannot read Kindle data.
- Multi-device sync (Settings > Network > Multi-device sync): Embrith devices on the same Wi-Fi are paired with a 6-digit code; tapping Sync merges reading places, bookmarks, reading time, recent books and book properties both ways. Only books that both devices have (same path, inside a chosen library folder) are included, and no book files are sent. Transfers are not encrypted, so use it only on a trusted network.

<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_network.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/network_ssh.png" width="31%">
</p>
<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/share_qr.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/sync_devices.png" width="31%">
</p>

### Power and System

- Sleep now, sleep timer, restart Embrith, restart Kindle, restart and update, exit back to Kindle.
- A user guide is shown on first run and stays available under Settings > System.
- Device name, time zone, 24-hour clock, language (Chinese / English), app management, memory view and freeing background apps.
- Battery usage (Settings > Power): daily use over the last 14 days, hourly drain and screen-on time for a day, and the share of each app and of sleep. Per-app use is an estimate based on foreground time.
- Advanced and compatibility: newer WebView, dex2oat optimization, shared folders, developer options (developer mode, writing logs to storage, USB connection detection, refresh and page animation settings; turning developer mode off restores all defaults).

<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_power.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/settings_system.png" width="31%">
</p>
<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/battery_usage.png" width="31%">
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/developer_options.png" width="31%">
</p>

### Reliability

- Safe updates: update packages are verified, and the previous version is restored if the new one fails to start.
- Local update: verified update and forced overwrite update.
- Online update: download the latest release from GitHub.
- Log reports: `embrith.sh report [minutes]` or Settings > System > Generate Log. Logs can be viewed and deleted from the list. Logs are written to RAM by default (to flash only when "Write logs to storage" is turned on in the developer options).

### Other

- Physical keyboard support, and on-screen Chinese and English input (EmbrithIME: offline Pinyin). Numbers such as times, page numbers, ports and pairing codes are entered on a built-in keypad.

<p>
<img src="https://raw.githubusercontent.com/yunshuangxiao/embrith/main/gh-pages/refs/shots/en/number_keypad.png" width="31%">
</p>

## Status

Tested on Kindle PW6: container boot and launcher, sleep and wake, app installation, SSH, SFTP, networking (slirp4netns), refresh engine, Wi-Fi, WebView, USB page, Chinese and English interfaces, screenshot gesture, system fonts, DNS settings, home widget layout, dex2oat tuning, local file reading, PDF reading, multi-device sync, battery usage, developer options, and more.

Not provided: audio and video playback.

## Installation

1. Copy the contents of the release package (`src/`) to `/mnt/us/embrith/src/` on your Kindle.
2. Copy the scripts in `documents/` to `/mnt/us/documents/`.
3. Run "Embrith Starter" from the Kindle library. It installs the verified package to `/mnt/us/system/embrith/` (keeping the previous version for rollback), then starts Android.
4. To exit, tap the power button at the top right of the Android home screen and choose Exit, or press and hold the top-left corner for 3 seconds.

Command line (SSH or shell): `embrith.sh start|stop|restart|status|log|report [minutes]|logcat|shot|disptest|fbdiag|icons|shell [cmd]|install <apk>|launch <package>`.

## Building from Source

- `aosp/`: AOSP patches, device tree, and build scripts (Linux, Podman build container; the AOSP source tree itself and third-party sources such as `android-ndk-r15c` and `swiftshader-2018`, `libk2pdfopt` and `mupdf` are not in this repository; get the last two by running `bash 12-k2pdfopt.sh` and `bash 14-mupdf.sh` in `aosp/`, before `05-apply.sh`).
- `host/`: Kindle-side components (shell scripts and C source code; cross-compiled with Zig via `host/tools/build.sh`).

> `aosp/` and `host/` are decoupled. Binary files are not committed to the repository.

## Version Notes

Earlier versions of the source and releases contained third-party source code (Mozhuo) used without authorization, a prebuilt WebView package redistributed without authorization (`com.google.android.webview`, Chromium 119.0.6045.194, from APKMirror), and third-party license information that was not listed in detail. These are no longer public.

Since v4.0.0, Embrith has restructured its source code and the implementation of some features, and added code source information and the matching license and copyright notices (see third_party/README.md).

If you downloaded the source or releases of an earlier version, please delete them, do not use or redistribute them, and use the latest version in this repository instead.

If you find any remaining omissions in attribution, sources or licenses, please let me know through [Issues](https://github.com/YunshuangXiao/embrith/issues), and I will look into it and address it as soon as possible.

## Merged External Contributions

- Kindle Colorsoft (KC) display support (RGBA display backend, color display switch, page-turn animations, etc.), contributed by GitHub user Emokable as a pull request and merged (v3.1.0). It covers `aosp/device/kindle/kc/` and `PR-KC.md` (the description of that pull request), plus related changes in the display protocol, the display daemon and the launcher settings.

## Acknowledgements

Ideas and technical references were drawn from KOReader, RetyOS, and VeraDroid.

Third-party components: AOSP, Chromium (WebView), fbink, dropbear, OpenSSH (sftp-server), slirp4netns, SwiftShader, MuPDF, k2pdfopt (libk2pdfopt), and openlipc (headers only, used at build time). Icons: Lucide. Pinyin dictionary: Android Pinyin IME (data obtained through RetyOS).

## AI-Assisted Development

The author sets the requirements and direction of Embrith; most code drafts, documentation and analysis are generated by Claude (Anthropic) in conversation. The author proposes requirements, adopts changes, and tests behavior on real hardware. The code has not been reviewed line by line, and anything not verified on a device is marked experimental. Every change is checked against known reference projects and third-party licenses for provenance, but AI-generated code may still resemble existing open-source code. If you find any omission in sources, attribution or licenses, please report it in [Issues](https://github.com/YunshuangXiao/embrith/issues) and I will look into it as soon as possible.

## Trademarks

Kindle and Amazon are trademarks of Amazon.com, Inc. or its affiliates, and Android is a trademark of Google LLC. Embrith is an independent open-source project and is not affiliated with, sponsored by, or endorsed by Amazon or Google. These names are used only to describe the devices and systems the project is compatible with.

## License

GPL-3.0-or-later; see the `LICENSE` file. Licenses of referenced projects and third-party components are listed in `third_party/README.md`.

The PDF components in the system image (MuPDF, k2pdfopt) are licensed under AGPL-3.0-or-later. Anyone distributing an image that contains them must also provide the corresponding source.

## Support Embrith

If you find Embrith useful, consider supporting its development.

[![Sponsor](https://img.shields.io/badge/Sponsor-Embrith-pink?logo=githubsponsors)](https://paypal.me/embrith)