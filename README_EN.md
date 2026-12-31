# CozyTing Link · Windows and Android

This is the main CozyTing Link repository. Upgrade in place to 0.7.15 or later. Starting with 1.0.6, both apps check GitHub first. If the connection fails, they retry through the CNB mirror. Both channels use the same packages and checksums.

[Project site](https://matrix-matrix.github.io/cozyting-link/en/) · [Privacy policy](https://matrix-matrix.github.io/cozyting-link/en/privacy.html) · [Device support](https://github.com/matrix-matrix/cozyting-link/blob/main/COMPATIBILITY.md) · [Report an issue](https://github.com/matrix-matrix/cozyting-link/issues/new/choose) · [Discussions](https://github.com/matrix-matrix/cozyting-link/discussions) · [Private security report](https://github.com/matrix-matrix/cozyting-link/security/advisories/new)

[简体中文](README.md) · [日本語](README_JA.md) · [Downloads](https://github.com/matrix-matrix/cozyting-link/releases/tag/v1.1.5) · [Build instructions](docs/link/build.md)

Play an audiobook on your phone and music on your PC. Mix both on Windows and play them in sync across multiple compatible Xiaomi speakers and smart displays, even of different models. Set the volume separately for each device.

[Windows 1.1.3 x64](https://github.com/matrix-matrix/cozyting-link/releases/download/v1.1.3/CozyTing-Windows-1.1.3-x64-Setup.exe) · [Android 1.1.5 arm64](https://github.com/matrix-matrix/cozyting-link/releases/download/v1.1.5/CozyTing-Link-Android-1.1.5-arm64-v8a.apk) · [CNB · Android 1.1.5](https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases/tag/v1.1.5) · [CNB · Windows 1.1.3](https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases/tag/v1.1.3) · [SHA-256](https://github.com/matrix-matrix/cozyting-link/releases/download/v1.1.5/SHA256SUMS.txt)

**Android 1.1.5** · In single-app mode the volume keys adjust your phone. In the notification, tap the speaker to mute or restore the group, tap the bar to set a level, or use − / + for five percentage points per tap. The same row appears when only the PC casts and remote control is allowed. Windows stays on 1.1.3. [Using the drawer](#pc-player-drawer) · [Reconnect one speaker](#reconnect-one-speaker) · [Adaptive buffering](#adaptive-buffering-for-wi-fi-mixing)

**[Smart display controls](#control-playback-from-a-smart-display)**. Pause and resume both players from either display. Change one song at a time and keep your place in an audiobook.

If a track in an app such as Spotify restricts playback capture, see [Bluetooth setup](#bluetooth-dual-casting). Windows shows separate PC and phone route labels under the title.

**Get the other app.** On Windows, open **Settings → About → Get Android app** and scan the QR code with your phone. You can enlarge or save the code, or copy the APK link. On Android, open **About → Get the Windows app** and copy or share the x64 installer link with your PC. These options also appear in the link panels before pairing.

Opening this tool checks GitHub and CNB for the release and tests the download links. The PC generates the QR code locally. It contains only a public URL. [Verify the file](https://matrix-matrix.github.io/cozyting-link/en/privacy.html#verify) and install on the target device, then pair using the six-digit code.

**Language and audio output.** Open Settings → General → Language on Windows. System default uses Chinese for Simplified Chinese display languages and English elsewhere. You can also select 简体中文 or English. An output named by Link follows the app language, appearing as 小米妙播 or Mi Play in Windows. Your custom names stay unchanged. On Android, PC link, pairing and mixer controls follow the selected app language.

**Mute or unmute from either device.** In **PC only** or **Both**, check that the default Windows output is the one Link uses for casting. When system volume control is active, the keyboard’s media mute key, the Windows taskbar speaker control, the speaker beside Master in Link and the Link speaker control on an authorized phone share the same mute state. You can mute with any one and unmute with another.

Mute silences the entire mix, including phone audio. Playback continues and each speaker keeps its level. If you close the phone app while the PC keeps casting, the speakers stay muted. Reconnect to unmute from the phone. Phone silent mode and Do Not Disturb are independent. When PC casting ends, Link restores the original PC volume and mute state. In **Phone only**, the PC’s keys control local audio.

**Capture scope.** The home screen has two equal buttons. PC link opens the collaboration panel. Tap the scope on the right to switch between Global Media and Single App in wireless mode on Android 13 or later. Only Single App shows the source picker and automatic selection switch. Global Media keeps playback controls. In Settings, Global Media is on the left. In compatibility mode, tap Global Media to see why only global capture is available. Choose Open Settings to find the capture engine. On Android 13 or later, switch to Seamless mode to enable Single App.

**Playback controls.** Choose where to play on the Android home screen or the right pane in Windows. The Android home screen controls the PC player. PC link contains pairing, Bluetooth and mixer settings. The three Windows remote buttons control the phone player. Choose Local above them to stop casting and stay connected.

### PC player drawer

When the PC is online and allows remote control from the phone, the drawer stays at the bottom of the Android home screen. Use the side buttons to change tracks on the PC and the round button to play or pause. Phone playback and speaker assignments stay as they are.

Tap the down arrow to fold the drawer, then tap the narrow bar to reopen it. Link remembers your choice. Folding leaves playback and automatic volume lowering active. The shadow fades as you reach the bottom of the list. The computer icon turns blue when connected and gray when offline.

[Expanded controls](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/pc-player-day.png) · [Folded home screen](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/folded-day.png) · [Dark mode](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/pc-player-night.png)

**Updating Link on Android**　If you have 0.7.7 or earlier, install the signed APK once from the [latest release](https://github.com/matrix-matrix/cozyting-link/releases/latest). Version 0.7.8 recognizes the new version tags for in-app updates.

**Windows update notices.** In **Settings → About**, **Check for Windows updates every 24 hours** is on by default. Link checks at most once every 24 hours, trying GitHub first and CNB if the connection fails. When a newer Windows release is available, click the notice beside the main window title. The tray menu and About also show the new version. Android-only releases do not trigger a Windows update.

**Installing an update.** Automatic checks never download or install the package. Even with automatic checks off, choose **Settings → About → Check updates** or use the tray menu at any time. Select **Download and install** to proceed. Link checks the manifest signature and verifies the installer. Installation stops PC casting and reopens Link with your settings intact.

**Do both apps need the same version?** No. Check **PC link → Connection details** on Android for the Windows version, or **Phone link → Connection & control** on Windows for the Android version. Older clients may omit it. Link suggests an update only when it can confirm that a feature such as remote speaker mute, audio repair or device selection sync is missing. You can keep casting while the suggestion is visible.

The Windows installer has no Authenticode signature. Verify the file against the published SHA-256 checksum before installing.

[Code signing policy](https://matrix-matrix.github.io/cozyting-link/en/signing.html) · [Components and licenses](windows/COMPONENTS.md) · [Windows test builds](https://github.com/matrix-matrix/cozyting-link/actions/workflows/windows-installer.yml)

Once the PC is online and allows remote control, the phone's **Output devices** section replaces the local playback row with four choices. Select both devices, only the PC, only the phone, or local playback on both. Disconnecting the PC restores the local row. Check for updates under **Settings → About**. Link follows [matrix-matrix/cozyting-link releases](https://github.com/matrix-matrix/cozyting-link/releases).

With PC control connected, the Android notification has two switches. Tap **Phone** or **PC** to switch that source between casting and local playback. The blue button indicates that the source is casting. When both devices play locally, the heading reads “Connected to PC”. When casting to multiple speakers or smart displays, the receiver names scroll between the source and the device count. Both apps show the room first and keep the device name as reported. Tap the timing control below a speaker name to adjust its delay. Tap the notification body, including its title and padding, or the Quick Settings tile to open the home screen. The system expand control retains its usual action. The switches work directly in the shade with paired wireless capture. For a new screen-sharing session, tap the title to confirm system consent. Without PC control, the two options are **Cast phone** and **Play locally**. Tap the gear on the home screen to open PC settings. [See the phone controls](docs/link/android.md#图标和电脑协同入口).

**Device selection and volume.** Discover the same speakers on both clients and allow remote control in both directions. Both clients show the same assignments. Phone and PC selections can differ. Choose a route separately. On Android, speaker sliders snap to 5% intervals. Each tap on − / + changes the level by five percentage points. Drag in the app or tap the notification bar. In PC-only casting, the phone’s on-screen master and individual device sliders control the speakers. Its physical volume keys adjust the phone itself. Confirm Windows firewall changes for new speaker addresses on private networks. The 250 ms preset keeps a 64 ms phone input target even after a short dropout.

**Windows settings.** Open Settings for startup, capture, volume protection, troubleshooting and updates. Audio automatically prefers the virtual device and falls back to loopback, which can play locally as well. Right-click the tray icon for four routes with a phone or two PC choices without one. [Audio settings](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/windows-audio.png) · [Advanced settings](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/windows-advanced.png)

**VB-CABLE setup.** The installer detects existing drivers. If missing, you can opt into a verified vendor download and choose Install Driver in the vendor window. By default, setup renames CABLE Input to Mi Play or 小米妙播 and preserves custom names. Uninstall restores changes made by Link. The shared driver stays installed unless you explicitly choose Remove Driver in the vendor tool.

**VB-CABLE device list.** The Windows installer hides the CABLE In 16ch playback endpoint by default. This disables that endpoint for other apps too. Clear the option if you use it. The regular cable input and CABLE Output stay available. Rerun setup with the option cleared or uninstall to restore a port hidden by CozyTing. A previously disabled port stays disabled.

**Group delay.** Start with Balanced (400 ms) for a Wi-Fi mix. Try 250 ms for faster response on a stable network or 800 ms for more headroom. Settings below 150 ms are experimental. The group setting applies to all selected speakers. Adjust a single speaker’s offset only when it consistently plays early or late.

Update both clients to the latest release. The PC prefers lossless phone audio and can use compact, independently decodable encrypted UDP packets to repair late frames. The app falls back to two TCP connections when UDP is unavailable. A network-wide outage can still interrupt playback. After an interrupted cast, Android can release a verified temporary mute. If the cause is uncertain, open the home screen to choose whether to restore the volume or stay muted.

**If Wi-Fi drops**  Link tries to resume the same cast after a brief Wi-Fi interruption. After 45 continuous seconds without a local network, the phone returns to local playback. The PC can reconnect automatically. Select phone or dual casting to send phone audio again.

The PC can keep casting during a mix. Link leaves the player running when the phone returns to local playback, so sound may come from the phone speaker. Reconnecting after a long period in airplane mode no longer triggers a wireless debugging prompt for the previous cast.

The 45-second timer only runs while the phone has no local network. In a direct cast, playback continues on any available speaker. If all speakers remain unreachable after 60 seconds of retries on the network, Link requests a pause and restores local output.

**Windows volume keys and mute.** While the PC casts alone or mixes both sources with system volume control active, Windows follows the group master without changing individual speaker levels. Adjusting the master changes each speaker by the same number of percentage points. For example, raising the master from 50% to 55% moves speakers at 30% and 50% to 35% and 55%. Lowering the master below the original minimum of 30% sets both speakers to the new value. They then move together until you adjust one separately or change the group. Changing one speaker leaves the master alone. Windows mute silences the whole mix and preserves the levels. With protection enabled, use CozyTing to confirm increases above the limit. Switching to phone-only or local playback restores the PC output, volume and mute state.

<p align="center">
  <a href="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/home-day.png"><img src="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/home-day.png" width="285" alt="Android · Light"></a>
  <a href="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/home-night.png"><img src="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/home-night.png" width="285" alt="Android · Dark"></a>
</p>

*Light and dark Android home screens with sample speakers and playback information.*

The Wireless debugging card shows the current system state. “On between casts” controls the idle setting. “While casting” controls what happens when the phone casts. Upgrading keeps on-demand users on Smart. Users who had the option off stay on Manual.

## ADB authorization timeout

Android normally expires each ADB authorization after seven days of inactivity, based on the last debugging connection the system recorded. Playing audio every day may not refresh it.

> [!WARNING]
> Disabling the timeout affects every trusted USB and wireless debugging device on this phone, including previously authorized computers. Their access will no longer expire from inactivity. Keep the timeout if you share a computer and revoke any access you no longer trust in Developer options.

The new pairing guide preselects “Keep ADB authorization from expiring after pairing”. Clear it before finishing if you want to keep the system timeout. Link applies it when you finish pairing with Advanced automation access. You can still pair without granting access.

Updating Link or verifying a saved pairing leaves the current setting alone. Go to Settings → Casting & Permissions → Wireless debugging → ADB authorization never expires. Turn the switch on to disable expiry or off to restore the previous interval.

Restore the timeout before revoking automation access or uninstalling Link. If it was already disabled and no previous interval was saved, Link restores seven days. If Android blocks the change, check Developer options.

Keep on controls wireless debugging during a cast. The timeout setting does not turn on debugging, trust new devices or repair a rejected pairing. Try Verify saved pairing first, then pair again if Android still rejects it.


## Getting started

1. Connect your computer, phone and MiPlay receivers to the same trusted home network. Windows 10 version 2004 or later requires [.NET 8 Desktop Runtime x64](https://dotnet.microsoft.com/download/dotnet/8.0). Choose system loopback, or select [VB-CABLE](https://vb-audio.com/Cable/) during setup for virtual output.
2. On Android 10 or later, use global playback capture with system consent. On Android 11 and later the defaults are wireless capture and global media. Complete wireless pairing before casting. Global media can include sounds from multiple apps. Single-app isolation requires Android 13 or later. This fork recognizes the Google Play edition of Fanqie Reader and can recover audio tracks that were already playing at switch time.
3. Keep the unlocked phone on the CozyTing Link home screen. In Windows, choose Phone link → Find phone, select your phone and click Pair. Enter the six-digit code shown on the PC into the phone. Open PC link manually if the pairing screen does not appear. Pair only devices you trust. New pairings enable two-way remote control and allow the PC to receive phone audio. With wireless capture configured, a paired PC can start casting even when the phone is locked. Pairing alone does not start casting. You can turn each permission off and it will stay off when you reconnect.
4. Pick **Phone**, **PC** or both on each speaker. Click **Both** to cast. Windows sends each speaker only its assigned audio. Set the balance in the mixer and adjust each device’s volume and delay in Outputs.

[![Windows controls for devices and volume on the left, phone and mix controls on the right](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/windows-rooms.png)](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/windows-rooms.png)

*In this Wi-Fi example, the living room gets both sources and the bedroom gets the phone. All addresses and levels are examples. Drag the window to a portrait display to stack the two columns.*

The optional volume-key accessibility service handles volume keys during casting. You can enable it manually in Android settings. On-demand toggling of that service and wireless debugging requires the powerful `WRITE_SECURE_SETTINGS` permission and compatible system behavior. These controls are optional. [Setup and revocation guide in Chinese](docs/link/android.md).

The mix was first heard on one Xiaomi Smart Home Screen 10 and later tested on [two together](COMPATIBILITY.md). Two simulated receivers were used to check group timing and recovery. Only MiPlay-compatible receivers are supported. See [source and changes](docs/link/changes.md) and [AGPL-3.0-only](LICENSE).

## Choose a source for each speaker

Use Android 1.1.5 and Windows 1.1.3 and allow mutual remote control and phone audio reception. Use Wi-Fi. In Windows, choose **Mi Play** as the system output first if you use the virtual cable. Edit **Phone** and **PC** in either output list. Changes sync in both directions.

| With **Both** selected | Living room | Bedroom |
| --- | --- | --- |
| Separate playback | PC music | Phone audiobook |
| Partial mix | Phone + PC | Phone audiobook |
| Same mix everywhere | Phone + PC | Phone + PC |

Use **Assign** on Windows or **Assign speakers** by the Android output list to copy either selection or select every speaker for both. Choose a new speaker before removing the last active destination for a source. **Phone only** and **PC only** preserve the other selection. Bluetooth combines both inputs at the PC and requires matching speaker lists. [Try the routing demo](https://matrix-matrix.github.io/cozyting-link/en/#assignment).

## Reconnect one speaker

If one speaker goes quiet, check the source and volume. Tap its icon or name on Android. On Windows, right-click the name or hover over it and click **⋯**, then choose **Reconnect this device**. Other speakers keep playing. Both apps pick up Xiaomi Home name changes when the speaker reports them. Its volume, delay offset and sources stay with the device.

An online speaker can still fail to connect back for audio. After three consecutive audio callback timeouts, Link pauses automatic retries for that speaker. Restart just that device, wait for it to rejoin the same network and retry.

In the Android PC player header or the Windows phone controls, turn on automatic lowering and select the percentage. Keep 15%, 32% (default), 60% or any value from 0% to 100% of the PC source level. If the PC source is at 80%, the default brings it to 25.6% while your phone plays, then back to 80%. Both apps sync the value. Only Wi-Fi speakers receiving both sources are affected. Bluetooth combines the sources before this control.

## Optional startup

- Windows **Settings → General → Launch at sign-in** starts Link in the tray when you sign in.
- Android **Desktop link → Remote control → Connect to PC on startup** reconnects after the first unlock following a reboot. After a manual disconnect, reconnect manually.

Neither option starts capture, casting or wireless debugging. The two switches are independent. Playback controls show the next action for the remote player. A blue pause button means that player is playing.

## Adaptive buffering for Wi-Fi mixing

Use Android 1.1.5 and Windows 1.1.3. Select **Phone** and **PC** on the same speaker, then choose **Both** over Wi-Fi. The PC automatically holds a little more phone audio when packets repeatedly arrive late. After about 22 seconds of stable input it gradually returns to the starting depth. There is no extra switch.

At the 400 ms group setting, the phone input starts near 149 ms and can grow to about 299 ms. This adds about 64 ms of initial headroom compared with the previous release. Phone audio can play a little later relative to PC audio. The speaker setting, individual offsets and volumes stay unchanged. This applies only to the phone input in a Wi-Fi mix.

The PC prefers lossless audio. An encrypted, compressed backup can fill gaps if it arrives in time. A prolonged interruption on both paths can still interrupt playback. [Compare all four presets](https://matrix-matrix.github.io/cozyting-link/en/#adaptive-buffer).

## Switch between phone casting and a Wi-Fi mix

Use Android 1.1.5 and Windows 1.1.3. Keep the paired devices on the same LAN, allow remote control in both directions and let the PC receive phone audio. On Windows, choose **Mi Play** as the system output and select the speakers.

1. Choose **Phone only** to play an audiobook from your phone.
2. Choose **Both** to add music on the speakers assigned to both sources. Your phone keeps casting while the PC prepares.
3. Choose **Phone only** again. The phone takes back its assigned speakers and PC audio plays locally.

Link transfers the master and individual levels, mute state, buffer setting and per-device delay adjustments. A short gap is still possible. Some speakers round the volume to the nearest supported step. After waking from sleep, Windows searches again once the network is ready. If a speaker is still missing, refresh the list and check the selection on both devices.

## Control playback from a smart display

With Fanqie reading on your phone and music playing on your PC, tap **Next** on the MiPlay screen to change the song without losing your place. Tap **Pause** to stop both players, then **Play** on either display to resume only the sessions Link paused. In a single-source cast, the display controls only the casting device.

Use Android 1.1.5 and Windows 1.1.3, pair them in Link and allow remote control in both directions. Grant notification access on Android. Players must support system media controls. Display volume keys change that device alone. Its slider follows the reported level.

On Windows, open **Phone link → Playback → Speaker skips**. On Android, open **PC link → Speaker track controls during a mix**. The settings sync in both directions.

<p align="center">
  <a href="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/tracks-en.png"><img src="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/tracks-en.png" width="38%" alt="Android automatic target and audiobook protection"></a>
  <a href="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/tracks-win-en.png"><img src="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/tracks-win-en.png" width="59%" alt="Speaker skips in the Windows Playback panel"></a>
</p>

- **Auto** sends Previous or Next to one active player without asking. If only one side is playing, it wins. With both active, music takes priority. If both are playing music, Link chooses the side most recently controlled in Link, otherwise the PC.
- **Phone / PC** locks the target. A paused, protected or unavailable target leaves the other player alone.
- **Skip audiobook apps** is on by default during a mix. It protects recognized readers even with a fixed target. It does not affect Pause or Play. Turn it off and select the phone to change chapters if the reader supports it.

Both the mainland and Google Play editions of Fanqie are recognized. Other players may report incomplete media types. If in doubt, pin the music source. We tested linked pause and resume over Wi-Fi and Bluetooth, phone-only controls and Bluetooth track changes on two Xiaomi Smart Display 10 units. Button support varies by firmware and player.

## Bluetooth dual casting

When an app restricts Wi-Fi playback capture, Android can send media to a paired Windows PC over Bluetooth. Windows mixes it with PC audio and sends it over your home network to MiPlay speakers. **Automatic switching can include PC sounds even from phone-only mode, including while Link is in the background.** Keep the switch off if you need single-app isolation or want PC audio to stay private.

1. Use Android 1.1.5 and Windows 1.1.3, pair them in Link on the same network, enable both remote controls and PC reception of phone audio, and allow mixing.
2. Pair the phone and PC separately in system Bluetooth settings. Allow Nearby devices when requested. The PC must support Bluetooth audio reception (A2DP Sink). Check the phone selected in Bluetooth settings on the PC.
3. Choose Mi Play as the Windows output, then select your speakers. Enable automatic switching on either client, or start dual casting and manually select Bluetooth. For Spotify, keep playback on **This phone**. The same PC name in Spotify Connect starts a different route.
4. Lower the speaker volume before testing. On Android 13 and later, Link temporarily maximizes the verified, unmuted PC Bluetooth route and restores it on exit unless you changed it. The system mix includes other phone media sent over Bluetooth. Use Wi-Fi for separate source controls.
5. Switching can briefly pause playback. Pause and track changes keep Bluetooth active. Return to Wi-Fi manually or stop casting to start the next session on Wi-Fi. Keep the PC awake, online and in Bluetooth range. Bluetooth-only speakers still cannot receive MiPlay.

[Illustrated setup](https://matrix-matrix.github.io/cozyting-link/en/#bluetooth)

## Optional Android permission

**Try basic control first.** Under **Settings → Casting & Permissions → Volume keys**, enable **Speaker volume in background**. During global media or Bluetooth dual casting, this usually works on the home and lock screens. With Fanqie Reader or another app in front, Android may adjust the phone’s volume instead. The optional helper can improve this, depending on the device and app.

**How the switches work.** Turning on **Enable the volume key helper while casting** also enables background control. The helper is requested only during global media or Bluetooth dual casting. Turning on **Keep assistance on between casts** in Link also enables background control once the service starts. In PC-only casting, the phone’s keys still adjust phone volume.

Turning off background control also turns off the on-demand option. Any accessibility service you started manually stays on. If you turn off just the on-demand option, you keep basic background control.

**Manual controls.** You can turn the helper on or off in Android Accessibility and manage wireless debugging in Developer options after pairing. These manual controls require no additional ADB grant.

**On the phone (Android 11+)** · [WRITE_SECURE_SETTINGS](https://developer.android.com/reference/android/Manifest.permission#WRITE_SECURE_SETTINGS) can change multiple protected system settings. Link uses it to manage its own volume key helper, wireless debugging and the device-wide ADB timeout. Grant it only to a build you trust.

1. Enable Developer options and Wireless debugging on trusted Wi-Fi. Pair Link with this phone once. PC pairing is a separate step.
2. In **Settings → Casting & Permissions**, choose **Smart**, **Keep on** or **ADB authorization never expires** under Wireless debugging, or enable the volume key helper while casting. If needed, Link explains how to grant **Advanced automation access**. You can cancel and manage the switches yourself.
3. Review the request and tap **Grant access**. Once verified, Link applies the selected mode or turns on the volume key helper and background control. Cancelling or failing verification leaves your preferences unchanged. Granting access separately does not select a mode.
4. To restore the ADB timeout, turn the switch off before you revoke access. To revoke, first end casting and volume-key remote control. Manually enable wireless debugging if needed. Choose **Revoke access → Revoke**, reopen Link if prompted, then check the status. The app retains your preferences. Check active services separately.

**USB fallback** · On a trusted computer, connect one USB-debugging phone and approve the connection. Run the following in PowerShell from the [Platform-Tools](https://developer.android.com/tools/releases/platform-tools) directory.

```powershell
.\adb.exe -d shell pm grant io.github.matrixmatrix.cozyting.link android.permission.WRITE_SECURE_SETTINGS
.\adb.exe -d shell "dumpsys package io.github.matrixmatrix.cozyting.link | grep 'android.permission.WRITE_SECURE_SETTINGS: granted='"
```

Check for `granted=true`. In Link, choose your wireless debugging mode and volume key preferences. For temporary volume key assistance, leave the service off between casts. For wireless debugging, keep Developer options enabled and connect to trusted Wi-Fi.

**Revoke over USB** · End casting and remote control, turn off both automatic switches, and check the services in Android settings. Revoking alone will not turn off active services. Run the following command and repeat the check above.

```powershell
.\adb.exe -d shell pm revoke io.github.matrixmatrix.cozyting.link android.permission.WRITE_SECURE_SETTINGS
```

This unofficial fork of [JasirVoriya/cozyting](https://github.com/JasirVoriya/cozyting) is based on [v0.9.14](https://github.com/JasirVoriya/cozyting/releases/tag/v0.9.14) and upstream fixes through [a0e3357](https://github.com/JasirVoriya/cozyting/tree/a0e3357e9baa71d9eb1594a17f46366be7857fbb).

[@matrix-matrix](https://github.com/matrix-matrix) developed and maintains the Windows GUI, PC audio capture, phone and PC mixing, and installer scripts for Link. The client loads `cozyting_core.dll`, built separately from the upstream Rust core with Link changes to per-device latency and packet timing. Link retains the upstream notices and [AGPL-3.0-only](LICENSE) license.
